//! The Windows side of dictation: watching the key, typing the text and
//! finding the graphics card.

use std::mem::{size_of, zeroed};
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::mpsc::Sender;
use std::sync::OnceLock;
use std::time::{Duration, Instant};
use winapi::shared::minwindef::{LPARAM, LRESULT, WPARAM};
use winapi::shared::winerror::ERROR_ACCESS_DENIED;
use winapi::um::errhandlingapi::{GetLastError, SetLastError};
use winapi::um::winuser::*;

/// Marks the keystrokes this app sends, so the key watcher skips them.
const OWN_INPUT: usize = 0x4149_524D;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum KeyEvent {
    Down,
    Up,
    /// Another key went down while the dictation key was held.
    Other,
    /// The answer to [`capture`]: the key to use from now on, or none (Esc).
    Captured(Option<u32>),
}

static KEY: AtomicU32 = AtomicU32::new(0);
static HELD: AtomicBool = AtomicBool::new(false);
static CAPTURE: AtomicBool = AtomicBool::new(false);
static EVENTS: OnceLock<Sender<KeyEvent>> = OnceLock::new();

/// Keys that can be the dictation key. Letters and the like are left out: the
/// key stops doing anything else, or would type while it is held.
pub fn key_name(vk: u32) -> Option<String> {
    Some(match vk as i32 {
        VK_RCONTROL => "Right Ctrl".into(),
        VK_LCONTROL => "Left Ctrl".into(),
        VK_RMENU => "Right Alt".into(),
        VK_RSHIFT => "Right Shift".into(),
        VK_RWIN => "Right Win".into(),
        VK_APPS => "Menu".into(),
        VK_CAPITAL => "Caps Lock".into(),
        VK_SCROLL => "Scroll Lock".into(),
        VK_PAUSE => "Pause".into(),
        VK_INSERT => "Insert".into(),
        n @ VK_F1..=VK_F24 => format!("F{}", n - VK_F1 + 1),
        _ => return None,
    })
}

/// Ctrl and Shift keep working for shortcuts; every other key is taken over
/// completely, so Alt opens no menu and Caps Lock does not switch.
fn passes_through(vk: u32) -> bool {
    matches!(vk as i32, VK_RCONTROL | VK_LCONTROL | VK_RSHIFT)
}

/// 0 switches the watching off.
pub fn set_key(vk: u32) {
    HELD.store(false, Ordering::SeqCst);
    KEY.store(vk, Ordering::SeqCst);
}

/// The next usable key pressed becomes a [`KeyEvent::Captured`].
pub fn capture(on: bool) {
    CAPTURE.store(on, Ordering::SeqCst);
}

fn send(event: KeyEvent) {
    if let Some(events) = EVENTS.get() {
        let _ = events.send(event);
    }
}

/// Returns true when Windows should not see the key press.
fn on_key(vk: u32, down: bool) -> bool {
    if CAPTURE.load(Ordering::SeqCst) {
        if !down {
            return false;
        }
        let choice = if vk as i32 == VK_ESCAPE {
            None
        } else if key_name(vk).is_some() {
            Some(vk)
        } else {
            return false;
        };
        CAPTURE.store(false, Ordering::SeqCst);
        send(KeyEvent::Captured(choice));
        return true;
    }
    let key = KEY.load(Ordering::SeqCst);
    if key == 0 {
        return false;
    }
    if vk == key {
        // Holding a key repeats the press.
        let was = HELD.swap(down, Ordering::SeqCst);
        if down != was {
            send(if down { KeyEvent::Down } else { KeyEvent::Up });
        }
        // Windows saw this key go down before it was watched: it must see it
        // come up too, or the key stays held down for every program.
        return (down || was) && !passes_through(vk);
    }
    // AltGr arrives as Left Ctrl plus Right Alt.
    let alt_gr = key as i32 == VK_RMENU && vk as i32 == VK_LCONTROL;
    if down && !alt_gr && HELD.load(Ordering::SeqCst) {
        send(KeyEvent::Other);
    }
    false
}

unsafe extern "system" fn hook(code: i32, wparam: WPARAM, lparam: LPARAM) -> LRESULT {
    if code == HC_ACTION {
        // SAFETY: for HC_ACTION Windows passes a valid KBDLLHOOKSTRUCT.
        let info = &*(lparam as *const KBDLLHOOKSTRUCT);
        if info.dwExtraInfo != OWN_INPUT {
            let down = matches!(wparam as u32, WM_KEYDOWN | WM_SYSKEYDOWN);
            if on_key(info.vkCode, down) {
                return 1;
            }
        }
    }
    CallNextHookEx(std::ptr::null_mut(), code, wparam, lparam)
}

/// Start watching the keyboard. Call once.
pub fn watch_keys(events: Sender<KeyEvent>) {
    if EVENTS.set(events).is_err() {
        return;
    }
    let started = std::thread::Builder::new().name("airmic-keys".into()).spawn(|| {
        // SAFETY: the hook procedure lives as long as the process, and this
        // thread runs the message loop the hook needs.
        unsafe {
            let handle = SetWindowsHookExW(WH_KEYBOARD_LL, Some(hook), std::ptr::null_mut(), 0);
            if handle.is_null() {
                log::error!("[Dictation] cannot watch the keyboard: {}", std::io::Error::last_os_error());
                return;
            }
            let mut message: MSG = zeroed();
            while GetMessageW(&mut message, std::ptr::null_mut(), 0, 0) > 0 {
                TranslateMessage(&message);
                DispatchMessageW(&message);
            }
            UnhookWindowsHookEx(handle);
        }
    });
    if let Err(e) = started {
        log::error!("[Dictation] cannot start the key watcher: {e}");
    }
}

fn unicode_input(unit: u16, up: bool) -> INPUT {
    // SAFETY: INPUT is plain data; the keyboard part is filled in below.
    unsafe {
        let mut input: INPUT = zeroed();
        input.type_ = INPUT_KEYBOARD;
        *input.u.ki_mut() = KEYBDINPUT {
            wVk: 0,
            wScan: unit,
            dwFlags: KEYEVENTF_UNICODE | if up { KEYEVENTF_KEYUP } else { 0 },
            time: 0,
            dwExtraInfo: OWN_INPUT,
        };
        input
    }
}

const MODIFIERS: [i32; 8] =
    [VK_LCONTROL, VK_RCONTROL, VK_LMENU, VK_RMENU, VK_LSHIFT, VK_RSHIFT, VK_LWIN, VK_RWIN];

/// A held Ctrl, Alt or Win would turn the text into shortcuts. Wait for them
/// to come up, then let go of any that Windows still believes is down.
fn free_modifiers() {
    let started = Instant::now();
    loop {
        // SAFETY: reads key states only.
        let held: Vec<i32> =
            MODIFIERS.into_iter().filter(|key| unsafe { GetAsyncKeyState(*key) } < 0).collect();
        if held.is_empty() {
            return;
        }
        if started.elapsed() > Duration::from_millis(1500) {
            log::warn!("[Dictation] keys still down before typing, letting go: {held:x?}");
            for key in held {
                let extended = matches!(key, VK_RCONTROL | VK_RMENU | VK_LWIN | VK_RWIN);
                let flags = KEYEVENTF_KEYUP | if extended { KEYEVENTF_EXTENDEDKEY } else { 0 };
                // SAFETY: plain values.
                unsafe { keybd_event(key as u8, 0, flags, OWN_INPUT) };
            }
            return;
        }
        std::thread::sleep(Duration::from_millis(10));
    }
}

/// Type `text` into whatever has the cursor.
///
/// A remote desktop (Airscale) catches every character, sends it to the other
/// computer and hides it from Windows. Windows then counts it as not typed, so
/// a low count is no failure. Small portions with a pause between them: such
/// programs pass on only a limited number of keys at a time.
pub fn type_text(text: &str) -> Result<(), String> {
    free_modifiers();
    let units: Vec<u16> = text.encode_utf16().collect();
    let mut caught = 0;
    for part in units.chunks(8) {
        let mut inputs: Vec<INPUT> = part
            .iter()
            .flat_map(|unit| [unicode_input(*unit, false), unicode_input(*unit, true)])
            .collect();
        // SAFETY: the pointer and count describe the vector above.
        let (sent, error) = unsafe {
            SetLastError(0);
            let sent = SendInput(inputs.len() as u32, inputs.as_mut_ptr(), size_of::<INPUT>() as i32);
            (sent as usize, GetLastError())
        };
        if sent < inputs.len() {
            if error == ERROR_ACCESS_DENIED {
                return Err("Windows refused the typing (access denied)".into());
            }
            caught += inputs.len() - sent;
        }
        std::thread::sleep(Duration::from_millis(10));
    }
    if caught > 0 {
        log::info!("[Dictation] another program took {caught} of {} key events", units.len() * 2);
    }
    Ok(())
}

/// Name of the first real graphics card, if there is one.
pub fn gpu() -> Option<(String, usize)> {
    use winapi::shared::dxgi::{
        CreateDXGIFactory1, IDXGIAdapter1, IDXGIFactory1, DXGI_ADAPTER_DESC1,
        DXGI_ADAPTER_FLAG_SOFTWARE,
    };
    use winapi::Interface;
    // SAFETY: plain COM calls; every returned object is released once.
    unsafe {
        let mut factory: *mut IDXGIFactory1 = std::ptr::null_mut();
        if CreateDXGIFactory1(&IDXGIFactory1::uuidof(), &mut factory as *mut _ as *mut _) < 0 {
            return None;
        }
        // Several cards can be there; the one with most own memory counts.
        let mut best: Option<(usize, String)> = None;
        let mut index = 0;
        let mut adapter: *mut IDXGIAdapter1 = std::ptr::null_mut();
        while (*factory).EnumAdapters1(index, &mut adapter) >= 0 {
            let mut desc: DXGI_ADAPTER_DESC1 = zeroed();
            let known = (*adapter).GetDesc1(&mut desc) >= 0;
            // Windows' own software renderer does not always say that it is one.
            let software = desc.Flags & DXGI_ADAPTER_FLAG_SOFTWARE != 0
                || (desc.VendorId == 0x1414 && desc.DeviceId == 0x8C);
            if known && !software {
                let end = desc.Description.iter().position(|c| *c == 0).unwrap_or(desc.Description.len());
                let name = String::from_utf16_lossy(&desc.Description[..end]).trim().to_string();
                if best.as_ref().is_none_or(|(memory, _)| desc.DedicatedVideoMemory > *memory) {
                    best = Some((desc.DedicatedVideoMemory, name));
                }
            }
            (*adapter).Release();
            index += 1;
        }
        (*factory).Release();
        best.map(|(memory, name)| (name, memory))
    }
}

/// Put `text` on the clipboard.
pub fn copy_text(text: &str) -> Result<(), String> {
    use winapi::um::winbase::{GlobalAlloc, GlobalFree, GlobalLock, GlobalUnlock, GMEM_MOVEABLE};
    let units: Vec<u16> = text.replace('\n', "\r\n").encode_utf16().chain([0]).collect();
    let failed = |what: &str| Err(format!("{what}: {}", std::io::Error::last_os_error()));
    // SAFETY: the memory is as large as the text, and it belongs to Windows
    // once SetClipboardData took it.
    unsafe {
        // Another program may be using the clipboard for a moment.
        let mut tries = 0;
        while OpenClipboard(std::ptr::null_mut()) == 0 {
            tries += 1;
            if tries == 25 {
                return failed("the clipboard is busy");
            }
            std::thread::sleep(Duration::from_millis(20));
        }
        EmptyClipboard();
        let memory = GlobalAlloc(GMEM_MOVEABLE, units.len() * 2);
        let target = if memory.is_null() { std::ptr::null_mut() } else { GlobalLock(memory) as *mut u16 };
        let mut result = Ok(());
        if target.is_null() {
            result = failed("no memory for the clipboard");
        } else {
            std::ptr::copy_nonoverlapping(units.as_ptr(), target, units.len());
            GlobalUnlock(memory);
            if SetClipboardData(CF_UNICODETEXT, memory).is_null() {
                result = failed("the clipboard refused the text");
                GlobalFree(memory);
            }
        }
        CloseClipboard();
        result
    }
}

/// Show a window above all others, near the bottom of the monitor in use,
/// without taking the cursor away from the program there. Returns what it did,
/// for the log.
///
/// # Safety
/// `hwnd` must be a live window handle.
pub unsafe fn show_quietly(hwnd: *mut std::ffi::c_void) -> String {
    let hwnd = hwnd as winapi::shared::windef::HWND;
    let front = GetForegroundWindow();
    let monitor = MonitorFromWindow(front, MONITOR_DEFAULTTOPRIMARY);
    let mut info: MONITORINFO = zeroed();
    info.cbSize = size_of::<MONITORINFO>() as u32;
    let mut own = zeroed();
    let mut other = zeroed();
    GetWindowRect(hwnd, &mut own);
    GetWindowRect(front, &mut other);
    let (mut x, mut y, mut keep) = (0, 0, SWP_NOMOVE);
    if GetMonitorInfoW(monitor, &mut info) != 0 {
        let area = info.rcMonitor;
        let gap = 84 * GetDpiForWindow(hwnd).max(96) as i32 / 96;
        x = area.left + (area.right - area.left - (own.right - own.left)) / 2;
        y = area.bottom - (own.bottom - own.top) - gap;
        keep = 0;
    }
    // Asking for "topmost" again does not lift a window that already is; the
    // top of that group does.
    let flags = SWP_NOSIZE | SWP_NOACTIVATE | SWP_NOOWNERZORDER;
    SetWindowPos(hwnd, HWND_TOPMOST, x, y, 0, 0, flags | keep | SWP_SHOWWINDOW);
    SetWindowPos(hwnd, HWND_TOP, 0, 0, 0, 0, flags | SWP_NOMOVE);
    let topmost = |w| GetWindowLongW(w, GWL_EXSTYLE) as u32 & WS_EX_TOPMOST != 0;
    format!(
        "sign at {x},{y}, visible {}, topmost {}; window in front {},{} to {},{}, topmost {}",
        IsWindowVisible(hwnd) != 0,
        topmost(hwnd),
        other.left,
        other.top,
        other.right,
        other.bottom,
        topmost(front),
    )
}

/// The counterpart of [`show_quietly`]; the window library does not know that
/// the window is showing, so it cannot hide it.
///
/// # Safety
/// `hwnd` must be a live window handle.
pub unsafe fn hide(hwnd: *mut std::ffi::c_void) {
    ShowWindow(hwnd as _, SW_HIDE);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_key_is_followed_and_shortcuts_are_noticed() {
        let (tx, rx) = std::sync::mpsc::channel();
        EVENTS.set(tx).unwrap();
        set_key(VK_RCONTROL as u32);
        let ctrl = VK_RCONTROL as u32;
        assert!(!on_key(ctrl, true));
        assert!(!on_key(ctrl, true)); // repeat
        assert!(!on_key(0x43, true)); // C
        assert!(!on_key(ctrl, false));
        assert!(!on_key(0x43, true));
        assert_eq!(rx.try_iter().collect::<Vec<_>>(), [KeyEvent::Down, KeyEvent::Other, KeyEvent::Up]);

        capture(true);
        assert!(!on_key(0x43, true)); // a letter cannot be the key
        assert!(on_key(VK_F9 as u32, true));
        assert_eq!(rx.try_iter().collect::<Vec<_>>(), [KeyEvent::Captured(Some(VK_F9 as u32))]);

        set_key(VK_F9 as u32);
        assert!(!on_key(VK_F9 as u32, false)); // pressed before it was watched
        assert!(on_key(VK_F9 as u32, true)); // taken over completely
        assert!(on_key(VK_F9 as u32, false));
        set_key(0);
        assert!(!on_key(VK_F9 as u32, true));
        assert_eq!(key_name(VK_F9 as u32).unwrap(), "F9");
    }
}
