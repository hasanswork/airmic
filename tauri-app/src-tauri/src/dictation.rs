//! AirMic dictation: hold a key, speak into the phone, and the words are
//! typed where the cursor is.
//!
//! Three threads: the key watcher (in `micyou_speech::win`), one that starts
//! and stops the recording, and one that owns the speech model. The windows
//! only ever see a [`View`], sent as `dictation-changed`.

use micyou_core::server::voice_tap::{self, VoiceTap};
use micyou_core::stats::NetworkStats;
use micyou_speech::engine::{self, Device, Engine};
use micyou_speech::model::{self, Model};
use serde::{Deserialize, Serialize};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::mpsc::{channel, Receiver, Sender};
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::{Duration, Instant};
use tauri::{AppHandle, Emitter, Manager, State as TauriState};

const OVERLAY: &str = "overlay";
/// VK_RCONTROL
const DEFAULT_KEY: u32 = 0xA3;
/// Sound is still on its way from the phone when the key is let go.
const TAIL: Duration = Duration::from_millis(350);
/// A shorter press is a slip.
const MIN_HOLD: Duration = Duration::from_millis(250);
/// A forgotten recording ends by itself.
const MAX_RECORDING: Duration = Duration::from_secs(300);

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum RunOn {
    Auto,
    Gpu,
    Cpu,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Settings {
    enabled: bool,
    key: u32,
    /// True: record while the key is held. False: one press starts, one stops.
    hold: bool,
    run_on: RunOn,
    model: Model,
}

impl Default for Settings {
    fn default() -> Self {
        Self { enabled: true, key: DEFAULT_KEY, hold: true, run_on: RunOn::Auto, model: Model::Parakeet }
    }
}

fn settings_path() -> PathBuf {
    micyou_core::config::config_dir().join("dictation.json")
}

impl Settings {
    fn load() -> Self {
        std::fs::read_to_string(settings_path())
            .ok()
            .and_then(|text| serde_json::from_str(&text).ok())
            .unwrap_or_default()
    }

    fn save(&self) {
        let path = settings_path();
        let written = path
            .parent()
            .map_or(Ok(()), std::fs::create_dir_all)
            .and_then(|()| std::fs::write(&path, serde_json::to_string_pretty(self).unwrap_or_default()));
        if let Err(e) = written {
            log::warn!("[Dictation] cannot save the settings: {e}");
        }
    }
}

#[derive(Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "lowercase")]
enum Phase {
    /// The speech model is not on this PC yet.
    None,
    Loading,
    Ready,
    Listening,
    Writing,
}

#[derive(Clone, Serialize)]
struct Download {
    model: Model,
    gpu: bool,
    done: u64,
    total: u64,
}

#[derive(Clone, Serialize)]
struct Last {
    text: String,
    ms: u64,
    gpu: bool,
}

/// `code` selects the sentence shown; `detail` is the technical reason.
#[derive(Clone, Serialize)]
struct Notice {
    code: &'static str,
    detail: String,
}

struct State {
    settings: Settings,
    phase: Phase,
    download: Option<Download>,
    /// What the loaded model runs on.
    device: Option<Device>,
    last: Option<Last>,
    notice: Option<Notice>,
    capturing: bool,
    gpu_name: Option<String>,
    strong_gpu: bool,
}

/// One line of the list to choose from.
#[derive(Clone, Serialize)]
struct Choice {
    id: Model,
    installed: bool,
    /// Bytes to download.
    size: u64,
}

/// What the windows show.
#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct View {
    enabled: bool,
    key_name: String,
    hold: bool,
    run_on: RunOn,
    phase: Phase,
    download: Option<Download>,
    on_gpu: Option<bool>,
    gpu_name: Option<String>,
    gpu_model: bool,
    gpu_size: u64,
    model: Model,
    models: Vec<Choice>,
    last: Option<Last>,
    notice: Option<Notice>,
    capturing: bool,
}

enum Job {
    /// Load, switch or drop the model to match the settings.
    Refresh,
    Transcribe(Vec<f32>),
}

pub struct Dictation {
    app: AppHandle,
    dir: PathBuf,
    state: Mutex<State>,
    tap: Arc<VoiceTap>,
    stats: Arc<NetworkStats>,
    jobs: Sender<Job>,
    cancel_download: AtomicBool,
    /// Counts overlay messages, so an old timer hides no newer one.
    flash: AtomicU64,
    /// Held while the overlay is shown or hidden.
    overlay: Mutex<()>,
}

fn key_name(vk: u32) -> String {
    #[cfg(windows)]
    if let Some(name) = micyou_speech::win::key_name(vk) {
        return name;
    }
    if vk == DEFAULT_KEY { "Right Ctrl".into() } else { format!("Key {vk}") }
}

/// Own memory of a graphics card, in bytes, that is worth using unasked. The
/// graphics part of a processor is no faster than the processor.
const STRONG_GPU: usize = 3_500_000_000;

/// `worth_it` only counts for the automatic choice.
fn wanted_device(run_on: RunOn, has_gpu: bool, gpu_model: bool, worth_it: bool) -> Device {
    let wanted = run_on == RunOn::Gpu || (run_on == RunOn::Auto && worth_it);
    if wanted && has_gpu && gpu_model { Device::Gpu } else { Device::Cpu }
}

fn to_model_rate(samples: &[f32]) -> Result<Vec<f32>, String> {
    let mut resampler =
        micyou_audio::RubatoResampler::new(voice_tap::SAMPLE_RATE as u32, engine::SAMPLE_RATE as u32, 1)
            .map_err(|e| e.to_string())?;
    // The resampler holds a little back; silence pushes the last word out.
    let mut input = samples.to_vec();
    input.resize(input.len() + voice_tap::SAMPLE_RATE / 10, 0.0);
    let mut out = Vec::new();
    resampler.resample(&input, 1, &mut out);
    Ok(out)
}

impl Dictation {
    /// Create the parts and start their threads.
    pub fn start(app: &AppHandle, tap: Arc<VoiceTap>, stats: Arc<NetworkStats>) -> Arc<Self> {
        let dir = app
            .path()
            .app_local_data_dir()
            .unwrap_or_else(|_| micyou_core::config::config_dir())
            .join("speech-model-v2");
        let (jobs, job_rx) = channel();
        let this = Arc::new(Self {
            app: app.clone(),
            dir,
            state: Mutex::new(State {
                settings: Settings::load(),
                phase: Phase::None,
                download: None,
                device: None,
                last: None,
                notice: None,
                capturing: false,
                gpu_name: None,
                strong_gpu: false,
            }),
            tap,
            stats,
            jobs,
            cancel_download: AtomicBool::new(false),
            flash: AtomicU64::new(0),
            overlay: Mutex::new(()),
        });
        let worker = this.clone();
        std::thread::Builder::new()
            .name("airmic-speech".into())
            .spawn(move || worker.run_jobs(job_rx))
            .expect("spawning a thread only fails on resource exhaustion");
        #[cfg(windows)]
        {
            let (events, event_rx) = channel();
            micyou_speech::win::watch_keys(events);
            let recorder = this.clone();
            std::thread::Builder::new()
                .name("airmic-dictation".into())
                .spawn(move || recorder.run_keys(event_rx))
                .expect("spawning a thread only fails on resource exhaustion");
        }
        let _ = this.jobs.send(Job::Refresh);
        this
    }

    fn lock(&self) -> MutexGuard<'_, State> {
        self.state.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    fn view(&self) -> View {
        let state = self.lock();
        View {
            enabled: state.settings.enabled,
            key_name: key_name(state.settings.key),
            hold: state.settings.hold,
            run_on: state.settings.run_on,
            phase: state.phase,
            download: state.download.clone(),
            on_gpu: state.device.map(|device| device == Device::Gpu),
            gpu_name: state.gpu_name.clone(),
            gpu_model: model::installed(&self.dir, state.settings.model, true),
            gpu_size: model::size(state.settings.model, true),
            model: state.settings.model,
            models: Model::ALL
                .into_iter()
                .map(|id| Choice {
                    id,
                    installed: model::installed(&self.dir, id, false),
                    size: model::size(id, false),
                })
                .collect(),
            last: state.last.clone(),
            notice: state.notice.clone(),
            capturing: state.capturing,
        }
    }

    /// Change the state, then tell the windows and the key watcher.
    fn change(&self, edit: impl FnOnce(&mut State)) {
        {
            let mut state = self.lock();
            edit(&mut state);
            #[cfg(windows)]
            {
                let on = state.settings.enabled && !matches!(state.phase, Phase::None | Phase::Loading);
                self.watch(if on { state.settings.key } else { 0 });
            }
        }
        if let Err(e) = self.app.emit("dictation-changed", self.view()) {
            log::warn!("[Dictation] cannot reach the window: {e}");
        }
    }

    /// Setting the key also forgets that it is held, so only do it on a change.
    #[cfg(windows)]
    fn watch(&self, key: u32) {
        static CURRENT: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0);
        if CURRENT.swap(key, Ordering::SeqCst) != key {
            micyou_speech::win::set_key(key);
        }
    }

    fn note(&self, code: &'static str, detail: impl ToString) {
        let detail = detail.to_string();
        log::warn!("[Dictation] {code}: {detail}");
        self.change(|state| state.notice = Some(Notice { code, detail }));
        self.show_overlay();
        self.hide_overlay_after(Duration::from_millis(2500));
    }

    // ---- The model ----

    fn run_jobs(&self, jobs: Receiver<Job>) {
        #[cfg(windows)]
        {
            let gpu = micyou_speech::win::gpu();
            log::info!("[Dictation] graphics card: {gpu:?}");
            self.change(|state| {
                state.strong_gpu = gpu.as_ref().is_some_and(|(_, memory)| *memory >= STRONG_GPU);
                state.gpu_name = gpu.map(|(name, _)| name);
            });
        }
        let mut engine: Option<Engine> = None;
        for job in jobs {
            match job {
                Job::Refresh => self.refresh(&mut engine),
                Job::Transcribe(samples) => self.transcribe(&mut engine, samples),
            }
        }
    }

    fn refresh(&self, engine: &mut Option<Engine>) {
        let (enabled, run_on, model, has_gpu, strong_gpu) = {
            let state = self.lock();
            (state.settings.enabled, state.settings.run_on, state.settings.model, state.gpu_name.is_some(), state.strong_gpu)
        };
        let installed = model::installed(&self.dir, model, false);
        if !installed || !enabled {
            *engine = None;
            let phase = if installed { Phase::Ready } else { Phase::None };
            self.change(|state| {
                state.phase = phase;
                state.device = None;
            });
            if !enabled {
                self.hide_overlay();
            }
            return;
        }
        self.create_overlay();
        // Parakeet for graphics cards was a download of its own: a choice made.
        let worth_it = model == Model::Parakeet || strong_gpu;
        let device = wanted_device(run_on, has_gpu, model::installed(&self.dir, model, true), worth_it);
        if engine.as_ref().is_some_and(|engine| engine.model() == model && engine.device() == device) {
            self.change(|state| state.phase = Phase::Ready);
            return;
        }
        self.change(|state| {
            state.phase = Phase::Loading;
            state.notice = None;
        });
        *engine = None; // free the memory first
        *engine = self.load(model, device);
        let device = engine.as_ref().map(Engine::device);
        self.change(|state| {
            state.device = device;
            state.phase = Phase::Ready;
        });
    }

    fn load(&self, model: Model, device: Device) -> Option<Engine> {
        // A faulty graphics driver can take the whole app down. The mark left
        // behind then keeps the next start on the processor.
        let mark = self.dir.join("gpu-starting");
        if device == Device::Gpu {
            if mark.exists() {
                let _ = std::fs::remove_file(&mark);
                self.update(|settings| settings.run_on = RunOn::Cpu);
                self.note("gpuFailed", "AirMic closed unexpectedly while starting the graphics card");
                return self.load(model, Device::Cpu);
            }
            let _ = std::fs::write(&mark, "");
        }
        let started = Instant::now();
        // The first run is slow; do it now instead of on the first sentence.
        let loaded = Engine::load(&self.dir, model, device).and_then(|mut engine| {
            engine.check()?;
            Ok(engine)
        });
        if device == Device::Gpu {
            let _ = std::fs::remove_file(&mark);
        }
        match loaded {
            Ok(engine) => {
                log::info!("[Dictation] model ready on {device:?} ({model:?}) after {} ms", started.elapsed().as_millis());
                Some(engine)
            }
            Err(e) if device == Device::Gpu => {
                self.note("gpuFailed", e);
                self.load(model, Device::Cpu)
            }
            Err(e) => {
                self.note("loadFailed", e);
                None
            }
        }
    }

    fn transcribe(&self, engine: &mut Option<Engine>, samples: Vec<f32>) {
        let seconds = samples.len() as f32 / voice_tap::SAMPLE_RATE as f32;
        let started = Instant::now();
        let model = self.lock().settings.model;
        let run = |engine: &mut Option<Engine>| -> Result<String, String> {
            let audio = to_model_rate(&samples)?;
            let engine = engine.as_mut().ok_or("the speech model is not loaded")?;
            engine.transcribe(&audio).map_err(|e| e.to_string())
        };
        if engine.is_none() {
            // Starting it failed earlier; the sentence is worth another try.
            *engine = self.load(model, Device::Cpu);
        }
        let mut result = run(engine);
        if let (Err(e), Some(Device::Gpu)) = (&result, engine.as_ref().map(Engine::device)) {
            // Lose the graphics card, not the sentence.
            self.note("gpuFailed", e);
            *engine = None;
            *engine = self.load(model, Device::Cpu);
            result = run(engine);
        }
        let device = engine.as_ref().map(Engine::device);
        let ms = started.elapsed().as_millis() as u64;
        let text = match result {
            Ok(text) => text,
            Err(e) => {
                self.finish(device, None);
                self.note("failed", e);
                return;
            }
        };
        // The words themselves stay out of the log.
        log::info!("[Dictation] {seconds:.1} s of speech took {ms} ms on {device:?}, {} characters", text.len());
        if text.is_empty() {
            self.finish(device, None);
            self.note("nothingHeard", "");
            return;
        }
        // The space keeps the next sentence apart.
        let typed = type_text(&format!("{text} "));
        // Also on the clipboard, to paste it again or where typing failed.
        #[cfg(windows)]
        if let Err(e) = micyou_speech::win::copy_text(&text) {
            log::warn!("[Dictation] cannot copy the text: {e}");
        }
        self.finish(device, Some(Last { text, ms, gpu: device == Some(Device::Gpu) }));
        match typed {
            Ok(()) => self.hide_overlay(),
            Err(e) => self.note("typeFailed", e),
        }
    }

    fn finish(&self, device: Option<Device>, last: Option<Last>) {
        self.change(|state| {
            state.device = device;
            // A new recording may have started meanwhile.
            if state.phase == Phase::Writing {
                state.phase = Phase::Ready;
            }
            if last.is_some() {
                state.last = last;
            }
        });
    }

    // ---- The key ----

    #[cfg(windows)]
    fn run_keys(&self, events: Receiver<micyou_speech::win::KeyEvent>) {
        use micyou_speech::win::KeyEvent;
        use std::sync::mpsc::RecvTimeoutError;
        let mut keys = Keys::default();
        loop {
            let act = match events.recv_timeout(Duration::from_secs(1)) {
                Ok(KeyEvent::Captured(key)) => {
                    if let Some(key) = key {
                        self.update(|settings| settings.key = key);
                    }
                    self.change(|state| state.capturing = false);
                    keys = Keys::default();
                    continue;
                }
                Ok(event) => {
                    let settings = self.lock().settings.clone();
                    // Only Ctrl and Shift are used for shortcuts as well.
                    let shortcuts = matches!(settings.key, 0xA1..=0xA3);
                    let press = match event {
                        KeyEvent::Down => Press::Down,
                        KeyEvent::Up => Press::Up,
                        _ => Press::Other,
                    };
                    keys.on(press, settings.hold, shortcuts, Instant::now())
                }
                Err(RecvTimeoutError::Timeout) => {
                    let lost = keys.recording.is_some() && !self.tap.is_live();
                    keys.expire(lost, Instant::now())
                }
                Err(RecvTimeoutError::Disconnected) => return,
            };
            match act {
                Some(Act::Start) => {
                    if !self.begin() {
                        keys.recording = None;
                    }
                }
                Some(Act::Stop) => self.end(),
                Some(Act::Cancel) => {
                    self.tap.stop();
                    self.change(|state| state.phase = Phase::Ready);
                    self.hide_overlay();
                }
                None => {}
            }
        }
    }

    #[cfg(windows)]
    fn begin(&self) -> bool {
        if self.stats.is_muted() {
            self.note("muted", "");
            return false;
        }
        if !self.tap.is_live() {
            self.note("noPhone", "");
            return false;
        }
        self.tap.start();
        self.change(|state| {
            state.phase = Phase::Listening;
            state.notice = None;
        });
        self.show_overlay();
        true
    }

    #[cfg(windows)]
    fn end(&self) {
        std::thread::sleep(TAIL);
        let samples = self.tap.stop();
        self.change(|state| state.phase = Phase::Writing);
        let _ = self.jobs.send(Job::Transcribe(samples));
    }

    // ---- Settings and download ----

    fn update(&self, edit: impl FnOnce(&mut Settings)) {
        self.change(|state| {
            edit(&mut state.settings);
            state.settings.save();
        });
    }

    fn download(self: &Arc<Self>, model: Model, gpu: bool) {
        {
            let mut state = self.lock();
            if state.download.is_some() {
                return;
            }
            state.download = Some(Download { model, gpu, done: 0, total: 0 });
            state.notice = None;
        }
        self.cancel_download.store(false, Ordering::Relaxed);
        self.change(|_| {});
        let this = self.clone();
        std::thread::spawn(move || {
            let mut told = Instant::now();
            let result = model::download(&this.dir, model, gpu, &this.cancel_download, |done, total| {
                if told.elapsed() > Duration::from_millis(300) || done == total {
                    told = Instant::now();
                    this.change(|state| state.download = Some(Download { model, gpu, done, total }));
                }
            });
            this.change(|state| state.download = None);
            match result {
                Ok(()) => {
                    log::info!("[Dictation] {model:?} downloaded (graphics card version: {gpu})");
                    this.update(|settings| {
                        settings.model = model;
                        if gpu {
                            settings.run_on = RunOn::Gpu;
                        }
                    });
                    let _ = this.jobs.send(Job::Refresh);
                }
                Err(_) if this.cancel_download.load(Ordering::Relaxed) => {}
                Err(e) => this.note("downloadFailed", e),
            }
        });
    }

    // ---- The small sign on screen while the window is hidden ----

    fn create_overlay(&self) {
        #[cfg(windows)]
        {
            if self.app.get_webview_window(OVERLAY).is_some() {
                return;
            }
            let built = tauri::WebviewWindowBuilder::new(
                &self.app,
                OVERLAY,
                tauri::WebviewUrl::App("index.html#/overlay".into()),
            )
            .title("AirMic dictation")
            .inner_size(300.0, 56.0)
            .decorations(false)
            .transparent(true)
            .shadow(false)
            .resizable(false)
            .skip_taskbar(true)
            .always_on_top(true)
            .focused(false)
            .focusable(false)
            .visible(false)
            .build();
            match built {
                Ok(window) => {
                    let _ = window.set_ignore_cursor_events(true);
                }
                Err(e) => log::warn!("[Dictation] cannot create the sign: {e}"),
            }
        }
    }

    fn show_overlay(&self) {
        let mine = self.flash.fetch_add(1, Ordering::SeqCst) + 1;
        self.lift_overlay(mine, true);
        // Other programs may come to the front, or be on another monitor, while
        // it shows: follow them.
        let app = self.app.clone();
        std::thread::spawn(move || loop {
            std::thread::sleep(Duration::from_millis(300));
            let Some(this) = app.try_state::<Arc<Dictation>>() else { return };
            if !this.lift_overlay(mine, false) {
                return;
            }
        });
    }

    /// False once the sign was hidden or shown anew since `mine`.
    fn lift_overlay(&self, mine: u64, tell: bool) -> bool {
        #[cfg(windows)]
        if let Some(Ok(hwnd)) = self.app.get_webview_window(OVERLAY).map(|window| window.hwnd()) {
            let _guard = self.overlay.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
            if self.flash.load(Ordering::SeqCst) != mine {
                return false;
            }
            // SAFETY: the window is alive, it was looked up just above.
            let done = unsafe { micyou_speech::win::show_quietly(hwnd.0 as _) };
            if tell {
                log::info!("[Dictation] {done}");
            }
            return true;
        }
        let _ = (mine, tell);
        false
    }

    fn hide_overlay(&self) {
        let _guard = self.overlay.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
        self.flash.fetch_add(1, Ordering::SeqCst);
        #[cfg(windows)]
        if let Some(Ok(hwnd)) = self.app.get_webview_window(OVERLAY).map(|window| window.hwnd()) {
            // SAFETY: the window is alive, it was looked up just above.
            unsafe { micyou_speech::win::hide(hwnd.0 as _) };
        }
    }

    fn hide_overlay_after(&self, wait: Duration) {
        let mine = self.flash.load(Ordering::SeqCst);
        let app = self.app.clone();
        std::thread::spawn(move || {
            std::thread::sleep(wait);
            if let Some(this) = app.try_state::<Arc<Dictation>>() {
                if this.flash.load(Ordering::SeqCst) == mine {
                    this.hide_overlay();
                }
            }
        });
    }
}

fn type_text(text: &str) -> Result<(), String> {
    #[cfg(windows)]
    return micyou_speech::win::type_text(text);
    #[cfg(not(windows))]
    {
        let _ = text;
        Err("typing is only available on Windows".into())
    }
}

#[derive(Clone, Copy)]
#[cfg_attr(not(windows), allow(dead_code))]
enum Press {
    Down,
    Up,
    Other,
}

#[derive(Debug, PartialEq, Eq)]
enum Act {
    Start,
    Stop,
    Cancel,
}

/// Turns key presses into recordings.
#[derive(Default)]
#[cfg_attr(not(windows), allow(dead_code))]
struct Keys {
    recording: Option<Instant>,
    /// Another key was pressed too, so this press was a shortcut.
    shortcut: bool,
}

#[cfg_attr(not(windows), allow(dead_code))]
impl Keys {
    fn on(&mut self, press: Press, hold: bool, shortcuts: bool, now: Instant) -> Option<Act> {
        match press {
            Press::Down => {
                self.shortcut = false;
                if hold && self.recording.is_none() {
                    self.recording = Some(now);
                    return Some(Act::Start);
                }
                None
            }
            Press::Other => {
                if !shortcuts {
                    return None;
                }
                self.shortcut = true;
                if hold && self.recording.take().is_some() {
                    return Some(Act::Cancel);
                }
                None
            }
            Press::Up if hold => {
                let since = self.recording.take()?;
                Some(if now - since < MIN_HOLD { Act::Cancel } else { Act::Stop })
            }
            Press::Up if self.shortcut => None,
            Press::Up => {
                if self.recording.take().is_some() {
                    return Some(Act::Stop);
                }
                self.recording = Some(now);
                Some(Act::Start)
            }
        }
    }

    fn expire(&mut self, phone_lost: bool, now: Instant) -> Option<Act> {
        let since = self.recording?;
        if phone_lost || now - since > MAX_RECORDING {
            self.recording = None;
            return Some(Act::Stop);
        }
        None
    }
}

// ---- Commands ----

type Handle<'a> = TauriState<'a, Arc<Dictation>>;

#[tauri::command]
pub fn get_dictation(dictation: Handle<'_>) -> View {
    dictation.view()
}

#[tauri::command]
pub fn set_dictation(
    dictation: Handle<'_>,
    enabled: Option<bool>,
    hold: Option<bool>,
    run_on: Option<RunOn>,
    model: Option<Model>,
) {
    let reload = enabled.is_some() || run_on.is_some() || model.is_some();
    dictation.update(|settings| {
        settings.enabled = enabled.unwrap_or(settings.enabled);
        settings.hold = hold.unwrap_or(settings.hold);
        settings.run_on = run_on.unwrap_or(settings.run_on);
        settings.model = model.unwrap_or(settings.model);
    });
    if reload {
        let _ = dictation.jobs.send(Job::Refresh);
    }
}

#[tauri::command]
pub fn download_dictation_model(dictation: Handle<'_>, model: Model, gpu: bool) {
    dictation.download(model, gpu);
}

#[tauri::command]
pub fn cancel_dictation_download(dictation: Handle<'_>) {
    dictation.cancel_download.store(true, Ordering::Relaxed);
}

#[tauri::command]
pub fn capture_dictation_key(dictation: Handle<'_>, on: bool) {
    #[cfg(windows)]
    micyou_speech::win::capture(on);
    dictation.change(|state| state.capturing = on);
}

#[cfg(test)]
mod tests {
    use super::*;

    fn at(start: Instant, ms: u64) -> Instant {
        start + Duration::from_millis(ms)
    }

    #[test]
    fn holding_records_and_a_slip_or_shortcut_does_not() {
        let t = Instant::now();
        let mut keys = Keys::default();
        assert_eq!(keys.on(Press::Down, true, true, t), Some(Act::Start));
        assert_eq!(keys.on(Press::Up, true, true, at(t, 900)), Some(Act::Stop));
        assert_eq!(keys.on(Press::Down, true, true, t), Some(Act::Start));
        assert_eq!(keys.on(Press::Up, true, true, at(t, 100)), Some(Act::Cancel));
        // Right Ctrl + C
        assert_eq!(keys.on(Press::Down, true, true, t), Some(Act::Start));
        assert_eq!(keys.on(Press::Other, true, true, at(t, 300)), Some(Act::Cancel));
        assert_eq!(keys.on(Press::Up, true, true, at(t, 900)), None);
        // With F9 as the key, other keys do not matter.
        assert_eq!(keys.on(Press::Down, true, false, t), Some(Act::Start));
        assert_eq!(keys.on(Press::Other, true, false, at(t, 300)), None);
        assert_eq!(keys.on(Press::Up, true, false, at(t, 900)), Some(Act::Stop));
    }

    #[test]
    fn toggle_starts_and_stops_and_ends_by_itself() {
        let t = Instant::now();
        let mut keys = Keys::default();
        assert_eq!(keys.on(Press::Down, false, true, t), None);
        assert_eq!(keys.on(Press::Up, false, true, t), Some(Act::Start));
        // A shortcut while recording does not stop it.
        assert_eq!(keys.on(Press::Down, false, true, t), None);
        assert_eq!(keys.on(Press::Other, false, true, t), None);
        assert_eq!(keys.on(Press::Up, false, true, t), None);
        assert_eq!(keys.expire(false, at(t, 1000)), None);
        assert_eq!(keys.on(Press::Down, false, true, t), None);
        assert_eq!(keys.on(Press::Up, false, true, t), Some(Act::Stop));
        assert_eq!(keys.on(Press::Up, false, true, t), Some(Act::Start));
        assert_eq!(keys.expire(true, at(t, 1000)), Some(Act::Stop));
        assert_eq!(keys.on(Press::Up, false, true, t), Some(Act::Start));
        assert_eq!(keys.expire(false, at(t, 301_000)), Some(Act::Stop));
    }

    #[test]
    fn older_settings_keep_working() {
        let old: Settings = serde_json::from_str(r#"{"enabled":true,"key":163,"hold":false,"runOn":"gpu"}"#).unwrap();
        assert!(old.model == Model::Parakeet && !old.hold && old.run_on == RunOn::Gpu);
        let new: Settings = serde_json::from_str(r#"{"model":"cohereNano"}"#).unwrap();
        assert!(new.model == Model::CohereNano);
        assert!(serde_json::to_string(&new).unwrap().contains(r#""model":"cohereNano""#));
    }

    #[test]
    fn the_graphics_card_is_only_used_when_everything_is_there() {
        assert_eq!(wanted_device(RunOn::Auto, true, true, true), Device::Gpu);
        assert_eq!(wanted_device(RunOn::Auto, true, false, true), Device::Cpu);
        assert_eq!(wanted_device(RunOn::Gpu, false, true, true), Device::Cpu);
        assert_eq!(wanted_device(RunOn::Cpu, true, true, true), Device::Cpu);
        assert_eq!(wanted_device(RunOn::Auto, true, true, false), Device::Cpu);
        assert_eq!(wanted_device(RunOn::Gpu, true, true, false), Device::Gpu);
    }

    #[test]
    fn audio_reaches_the_model_at_its_rate() {
        let out = to_model_rate(&vec![0.1; voice_tap::SAMPLE_RATE * 2]).unwrap();
        assert!((out.len() as i64 - 2 * engine::SAMPLE_RATE as i64).abs() < 2_000, "{}", out.len());
    }
}
