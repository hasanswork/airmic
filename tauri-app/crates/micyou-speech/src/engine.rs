//! Speech models on ONNX Runtime: 16 kHz mono in, English text out.
//! Parakeet is here, Cohere Transcribe in [`crate::cohere`].

use crate::cohere::Cohere;
use crate::model::Model;
use ort::environment::Environment;
use ort::session::builder::{AutoDevicePolicy, GraphOptimizationLevel, SessionBuilder};
use ort::session::Session;
use ort::value::TensorRef;
use std::path::Path;
use std::sync::Mutex;

pub const SAMPLE_RATE: usize = 16_000;

/// The encoder shrinks 10 ms frames by 8, so one step is 80 ms.
const MAX_TOKENS_PER_STEP: usize = 10;
/// The model accepts 399 s. Shorter pieces keep memory use and waiting low.
const MAX_CHUNK: usize = 60 * SAMPLE_RATE;
/// A chunk is cut at its quietest point within this much of its end.
const CUT_SEARCH: usize = 12 * SAMPLE_RATE;
/// The model tends to drop a first word that starts at sample zero.
pub(crate) const LEAD_SILENCE: usize = SAMPLE_RATE / 4;

/// Audio lengths on the graphics card are rounded up to this.
pub(crate) const GPU_STEP: usize = 5 * SAMPLE_RATE;

/// What the model runs on.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Device {
    Cpu,
    Gpu,
}

pub(crate) type Error = Box<dyn std::error::Error + Send + Sync>;

enum Kind {
    Parakeet(Parakeet),
    Cohere(Cohere),
}

pub struct Engine {
    model: Model,
    device: Device,
    kind: Kind,
}

struct Parakeet {
    preprocessor: Session,
    encoder: Session,
    decoder: Session,
    vocab: Vec<String>,
    blank: usize,
    state_len: usize,
    layers: usize,
    device: Device,
}

fn cpu_threads() -> usize {
    // Physical cores do the work; more threads than that only add waiting.
    let logical = std::thread::available_parallelism().map_or(4, |n| n.get());
    (logical / 2).clamp(2, 8)
}

/// ONNX Runtime allows one environment per process, even after it was dropped,
/// and the model is loaded again on every switch: keep it.
fn environment() -> Result<Environment, Error> {
    static KEPT: Mutex<Option<Environment>> = Mutex::new(None);
    let mut kept = KEPT.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    if let Some(environment) = kept.as_ref() {
        return Ok(environment.clone());
    }
    let environment = ort::init().with_name("airmic").with_telemetry(false).build()?;
    *kept = Some(environment.clone());
    Ok(environment)
}

/// Said openly: left alone, `ort` asks for the most efficient device, which
/// can be a graphics chip.
fn on_processor(builder: SessionBuilder) -> Result<SessionBuilder, Error> {
    Ok(builder
        .with_auto_device(AutoDevicePolicy::PreferCPU)
        .map_err(|e| e.to_string())?)
}

pub(crate) fn open(environment: &Environment, path: &Path, device: Device) -> Result<Session, Error> {
    let builder = Session::builder(environment)
        .map_err(|e| e.to_string())?
        .with_optimization_level(GraphOptimizationLevel::All)
        .map_err(|e| e.to_string())?
        .with_intra_threads(cpu_threads())
        .map_err(|e| e.to_string())?;
    #[cfg(windows)]
    let builder = if device == Device::Gpu {
        // DirectML needs a sequential session without memory patterns. An
        // unusable card is an error here, so the caller can fall back openly.
        builder
            .with_memory_pattern(false)
            .map_err(|e| e.to_string())?
            .with_parallel_execution(false)
            .map_err(|e| e.to_string())?
            .with_execution_providers([ort::ep::DirectML::default()
                .with_performance_preference(ort::ep::directml::PerformancePreference::HighPerformance)
                .build()
                .error_on_failure()])
            .map_err(|e| e.to_string())?
    } else {
        on_processor(builder)?
    };
    #[cfg(not(windows))]
    if device == Device::Gpu {
        return Err("the graphics card is only used on Windows".into());
    }
    #[cfg(not(windows))]
    let builder = on_processor(builder)?;
    let mut builder = builder;
    Ok(builder
        .commit_from_file(path)
        .map_err(|e| format!("{}: {e}", path.display()))?)
}

fn load_vocab(path: &Path) -> Result<Vec<String>, Error> {
    let mut vocab = Vec::new();
    for line in std::fs::read_to_string(path)?.lines() {
        let Some((token, id)) = line.rsplit_once(' ') else {
            continue;
        };
        let id: usize = id.trim().parse()?;
        if vocab.len() <= id {
            vocab.resize(id + 1, String::new());
        }
        vocab[id] = token.to_string();
    }
    Ok(vocab)
}

pub(crate) fn argmax(values: &[f32]) -> usize {
    let mut best = 0;
    for (i, v) in values.iter().enumerate() {
        if *v > values[best] {
            best = i;
        }
    }
    best
}

/// SentencePiece marks a word start with U+2581.
fn join_tokens(vocab: &[String], ids: &[usize]) -> String {
    ids.iter()
        .filter_map(|id| vocab.get(*id))
        .filter(|token| !(token.starts_with('<') && token.ends_with('>')))
        .map(String::as_str)
        .collect::<String>()
        .replace('\u{2581}', " ")
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

/// Splits long audio at quiet points so no word is cut in half.
fn chunks(samples: &[f32], max: usize, search: usize) -> Vec<&[f32]> {
    let mut rest = samples;
    let mut out = Vec::new();
    while rest.len() > max {
        const WINDOW: usize = SAMPLE_RATE / 5;
        let from = max - search;
        let cut = (from..max - WINDOW)
            .step_by(WINDOW / 4)
            .min_by(|a, b| {
                let energy = |at: usize| rest[at..at + WINDOW].iter().map(|s| s * s).sum::<f32>();
                energy(*a).total_cmp(&energy(*b))
            })
            .unwrap_or(from)
            + WINDOW / 2;
        let (head, tail) = rest.split_at(cut);
        out.push(head);
        rest = tail;
    }
    out.push(rest);
    out
}

impl Engine {
    /// `base` holds the files listed in [`crate::model`].
    pub fn load(base: &Path, model: Model, device: Device) -> Result<Self, Error> {
        let (dir, environment) = (model.dir(base), environment()?);
        let kind = match model {
            Model::Parakeet => Kind::Parakeet(Parakeet::load(&environment, &dir, device)?),
            Model::CohereNano | Model::CohereLarge => Kind::Cohere(Cohere::load(&environment, &dir, device)?),
        };
        Ok(Self { model, device, kind })
    }

    pub fn device(&self) -> Device {
        self.device
    }

    pub fn model(&self) -> Model {
        self.model
    }

    /// Transcribe 16 kHz mono samples, without "um" and "hmm".
    pub fn transcribe(&mut self, samples: &[f32]) -> Result<String, Error> {
        let (max, search) = match self.kind {
            Kind::Parakeet(_) => (MAX_CHUNK, CUT_SEARCH),
            Kind::Cohere(_) => (crate::cohere::MAX_CHUNK, crate::cohere::CUT_SEARCH),
        };
        let mut parts = Vec::new();
        for chunk in chunks(samples, max, search) {
            let text = match &mut self.kind {
                Kind::Parakeet(parakeet) => parakeet.transcribe(chunk)?,
                Kind::Cohere(cohere) => cohere.transcribe(chunk)?,
            };
            if !text.is_empty() {
                parts.push(text);
            }
        }
        Ok(crate::tidy::tidy(&parts.join(" ")))
    }

    /// Some graphics drivers answer with nonsense instead of an error: let the
    /// model hear a known sentence. This also prepares the card.
    pub fn check(&mut self) -> Result<(), Error> {
        // From LibriSpeech (CC BY 4.0), a reading of the public domain.
        let spoken: Vec<f32> = include_bytes!("check.pcm")
            .chunks_exact(2)
            .map(|b| i16::from_le_bytes([b[0], b[1]]) as f32 / 32768.0)
            .collect();
        let heard = self.transcribe(&spoken)?;
        if heard.to_lowercase().contains("where is my brother now") {
            Ok(())
        } else {
            Err(format!("the test sentence came out wrong ({} characters)", heard.len()).into())
        }
    }
}

impl Parakeet {
    fn load(environment: &Environment, dir: &Path, device: Device) -> Result<Self, Error> {
        let encoder_name = match device {
            Device::Cpu => crate::model::ENCODER_CPU,
            Device::Gpu => crate::model::ENCODER_GPU,
        };
        let encoder = open(environment, &dir.join(encoder_name), device)?;
        // The two small parts run many tiny steps, which a graphics card only
        // slows down with copying.
        let decoder = open(environment, &dir.join(crate::model::DECODER), Device::Cpu)?;
        let preprocessor = open(environment, &dir.join(crate::model::PREPROCESSOR), Device::Cpu)?;
        let vocab = load_vocab(&dir.join(crate::model::VOCAB))?;
        let blank = vocab
            .iter()
            .position(|token| token == "<blk>")
            .ok_or("the vocabulary has no blank token")?;
        let (layers, state_len) = decoder
            .inputs()
            .iter()
            .find(|input| input.name() == "input_states_1")
            .and_then(|input| input.dtype().tensor_shape())
            .filter(|shape| shape.len() == 3 && shape[0] > 0 && shape[2] > 0)
            .map(|shape| (shape[0] as usize, shape[2] as usize))
            .ok_or("unexpected decoder input")?;
        Ok(Self {
            preprocessor,
            encoder,
            decoder,
            vocab,
            blank,
            state_len,
            layers,
            device,
        })
    }

    fn transcribe(&mut self, samples: &[f32]) -> Result<String, Error> {
        let mut padded = vec![0.0f32; LEAD_SILENCE];
        padded.extend_from_slice(samples);
        // A few frames of silence let the last word finish.
        padded.resize(padded.len() + LEAD_SILENCE, 0.0);

        let wave_len = [padded.len() as i64];
        if self.device == Device::Gpu {
            // The graphics card prepares itself for every new length, which
            // takes long; a few fixed lengths are prepared once each. The
            // model is told the real length above.
            padded.resize(padded.len().next_multiple_of(GPU_STEP), 0.0);
        }
        let features = self.preprocessor.run(ort::inputs![
            "waveforms" => TensorRef::from_array_view(([1usize, padded.len()], padded.as_slice()))?,
            "waveforms_lens" => TensorRef::from_array_view(([1usize], &wave_len[..]))?,
        ])?;
        let encoded = self.encoder.run(ort::inputs![
            "audio_signal" => &features["features"],
            "length" => &features["features_lens"],
        ])?;
        let (shape, frames) = encoded["outputs"].try_extract_tensor::<f32>()?;
        let (_, lengths) = encoded["encoded_lengths"].try_extract_tensor::<i64>()?;
        // [1, width, steps]
        let (width, steps) = (shape[1] as usize, shape[2] as usize);
        let used = (lengths[0] as usize).min(steps);

        let state_shape = [self.layers, 1, self.state_len];
        let mut state_1 = vec![0.0f32; self.layers * self.state_len];
        let mut state_2 = state_1.clone();
        let mut frame = vec![0.0f32; width];
        let mut ids: Vec<usize> = Vec::new();
        let (mut step, mut emitted) = (0, 0);
        while step < used {
            for (i, value) in frame.iter_mut().enumerate() {
                *value = frames[i * steps + step];
            }
            let last = [ids.last().copied().unwrap_or(self.blank) as i32];
            let outputs = self.decoder.run(ort::inputs![
                "encoder_outputs" => TensorRef::from_array_view(([1usize, width, 1], frame.as_slice()))?,
                "targets" => TensorRef::from_array_view(([1usize, 1], &last[..]))?,
                "target_length" => TensorRef::from_array_view(([1usize], &[1i32][..]))?,
                "input_states_1" => TensorRef::from_array_view((state_shape, state_1.as_slice()))?,
                "input_states_2" => TensorRef::from_array_view((state_shape, state_2.as_slice()))?,
            ])?;
            let (_, logits) = outputs["outputs"].try_extract_tensor::<f32>()?;
            // The model answers with a token and with how many steps it covers.
            let (tokens, durations) = logits.split_at(self.vocab.len());
            let token = argmax(tokens);
            let skip = if durations.is_empty() { 0 } else { argmax(durations) };
            if token != self.blank {
                let (_, new_1) = outputs["output_states_1"].try_extract_tensor::<f32>()?;
                let (_, new_2) = outputs["output_states_2"].try_extract_tensor::<f32>()?;
                state_1.copy_from_slice(new_1);
                state_2.copy_from_slice(new_2);
                ids.push(token);
                emitted += 1;
            }
            if skip > 0 {
                step += skip;
                emitted = 0;
            } else if token == self.blank || emitted == MAX_TOKENS_PER_STEP {
                step += 1;
                emitted = 0;
            }
        }
        Ok(join_tokens(&self.vocab, &ids))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tokens_become_words() {
        let vocab: Vec<String> = ["<unk>", "\u{2581}Hello", ",", "\u{2581}wor", "ld", "."]
            .map(String::from)
            .to_vec();
        assert_eq!(join_tokens(&vocab, &[0, 1, 2, 3, 4, 5]), "Hello, world.");
        assert_eq!(join_tokens(&vocab, &[]), "");
    }

    #[test]
    fn long_audio_is_cut_at_the_quiet_point_and_loses_nothing() {
        let mut samples = vec![0.5f32; 70 * SAMPLE_RATE];
        let quiet = 55 * SAMPLE_RATE;
        samples[quiet..quiet + SAMPLE_RATE / 2].fill(0.0);
        let parts = chunks(&samples, MAX_CHUNK, CUT_SEARCH);
        assert_eq!(parts.len(), 2);
        assert!((quiet..quiet + SAMPLE_RATE / 2).contains(&parts[0].len()));
        assert_eq!(parts.iter().map(|p| p.len()).sum::<usize>(), samples.len());
        assert_eq!(chunks(&samples[..SAMPLE_RATE], MAX_CHUNK, CUT_SEARCH).len(), 1);
    }
}
