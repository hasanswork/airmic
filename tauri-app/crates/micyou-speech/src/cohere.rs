//! Cohere Transcribe 2 and 2 Nano: an encoder that hears the whole piece at
//! once, and a decoder that writes it token by token.

use crate::engine::{argmax, open, Device, Error, GPU_STEP, LEAD_SILENCE, SAMPLE_RATE};
use crate::model::{COHERE_DECODER, COHERE_ENCODER, COHERE_VOCAB, PREPROCESSOR};
use ort::environment::Environment;
use ort::memory::Allocator;
use ort::session::{OutputSelector, RunOptions, Session, SessionInputValue};
use ort::value::{DynValue, Tensor, TensorRef};
use std::borrow::Cow;
use std::path::Path;

/// The model was made for up to 35 s at a time.
pub const MAX_CHUNK: usize = 34 * SAMPLE_RATE;
pub const CUT_SEARCH: usize = 8 * SAMPLE_RATE;
/// It invents words for shorter sounds.
const MIN_LENGTH: usize = 2 * SAMPLE_RATE;
/// Below this loudest sample nobody spoke.
const SILENT: f32 = 0.001;
const MAX_TOKENS: usize = 500;

/// "Write what is said in English, with punctuation, as spoken." The clean
/// mode leaves the commas of a removed "um" behind; `tidy` does better.
const PROMPT: [&str; 6] =
    ["\u{2581}", "<|startofcontext|>", "<|startoftranscript|>", "<|pnc|>", "<|verbatim|>", "<|en|>"];
const END: &str = "<|endoftext|>";

pub struct Cohere {
    preprocessor: Session,
    encoder: Session,
    decoder: Session,
    vocab: Vec<String>,
    prompt: Vec<i64>,
    end: usize,
    /// Names and shapes of what the decoder remembers between two tokens.
    memory: Vec<(String, [usize; 4])>,
    device: Device,
}

fn load_vocab(json: &str) -> Result<Vec<String>, Error> {
    let json: serde_json::Value = serde_json::from_str(json)?;
    let mut vocab = Vec::new();
    let mut put = |id: Option<u64>, token: &str| {
        let Some(id) = id.map(|id| id as usize).filter(|id| *id < 1 << 20) else {
            return;
        };
        if vocab.len() <= id {
            vocab.resize(id + 1, String::new());
        }
        vocab[id] = token.to_string();
    };
    for (token, id) in json["model"]["vocab"].as_object().ok_or("the tokenizer has no vocabulary")? {
        put(id.as_u64(), token);
    }
    for added in json["added_tokens"].as_array().into_iter().flatten() {
        put(added["id"].as_u64(), added["content"].as_str().unwrap_or_default());
    }
    Ok(vocab)
}

/// "<0xE2>" stands for one byte, "<|en|>" and the like for no text.
fn join_tokens(vocab: &[String], ids: &[usize]) -> String {
    let mut bytes = Vec::new();
    for token in ids.iter().filter_map(|id| vocab.get(*id)) {
        let byte = token
            .strip_prefix("<0x")
            .and_then(|rest| rest.strip_suffix('>'))
            .and_then(|hex| u8::from_str_radix(hex, 16).ok());
        if let Some(byte) = byte {
            bytes.push(byte);
        } else if !(token.starts_with('<') && token.ends_with('>')) {
            bytes.extend_from_slice(token.replace('\u{2581}', " ").as_bytes());
        }
    }
    String::from_utf8_lossy(&bytes).split_whitespace().collect::<Vec<_>>().join(" ")
}

impl Cohere {
    pub fn load(environment: &Environment, dir: &Path, device: Device) -> Result<Self, Error> {
        let encoder = open(environment, &dir.join(COHERE_ENCODER), device)?;
        // Many tiny steps: a graphics card only slows them down with copying.
        let decoder = open(environment, &dir.join(COHERE_DECODER), Device::Cpu)?;
        let preprocessor = open(environment, &dir.join(PREPROCESSOR), Device::Cpu)?;
        let vocab = load_vocab(&std::fs::read_to_string(dir.join(COHERE_VOCAB))?)?;
        let id = |token: &str| {
            vocab
                .iter()
                .position(|t| t == token)
                .ok_or_else(|| Error::from(format!("the vocabulary has no {token}")))
        };
        let end = id(END)?;
        let prompt = PROMPT.iter().map(|t| Ok(id(t)? as i64)).collect::<Result<_, Error>>()?;
        let memory = decoder
            .inputs()
            .iter()
            .filter(|input| input.name().starts_with("past_key_values."))
            .filter_map(|input| {
                let shape = input.dtype().tensor_shape()?;
                (shape.len() == 4 && shape[1] > 0 && shape[3] > 0)
                    .then(|| (input.name().to_string(), [1, shape[1] as usize, 0, shape[3] as usize]))
            })
            .collect::<Vec<_>>();
        if memory.is_empty() {
            return Err("unexpected decoder input".into());
        }
        Ok(Self { preprocessor, encoder, decoder, vocab, prompt, end, memory, device })
    }

    pub fn transcribe(&mut self, samples: &[f32]) -> Result<String, Error> {
        if samples.iter().all(|s| s.abs() < SILENT) {
            return Ok(String::new());
        }
        let mut padded = vec![0.0f32; LEAD_SILENCE];
        padded.extend_from_slice(samples);
        padded.resize((padded.len() + LEAD_SILENCE).max(MIN_LENGTH), 0.0);
        if self.device == Device::Gpu {
            // A few fixed lengths, as for Parakeet. This encoder cannot be told
            // the real length, so the silence counts as part of the recording.
            padded.resize(padded.len().next_multiple_of(GPU_STEP), 0.0);
        }
        let wave_len = [padded.len() as i64];
        let features = self.preprocessor.run(ort::inputs![
            "waveforms" => TensorRef::from_array_view(([1usize, padded.len()], padded.as_slice()))?,
            "waveforms_lens" => TensorRef::from_array_view(([1usize], &wave_len[..]))?,
        ])?;
        // [1, bands, frames] to [1, frames, bands]
        let (shape, values) = features["features"].try_extract_tensor::<f32>()?;
        let (bands, frames) = (shape[1] as usize, shape[2] as usize);
        let mut turned = Vec::with_capacity(values.len());
        for frame in 0..frames {
            turned.extend((0..bands).map(|band| values[band * frames + frame]));
        }
        // Its other two outputs only serve time stamps.
        let options = RunOptions::new()?.with_outputs(OutputSelector::no_default().with("last_hidden_state"));
        let encoded = self.encoder.run_with_options(
            ort::inputs!["input_features" => TensorRef::from_array_view(([1usize, frames, bands], turned.as_slice()))?],
            &options,
        )?;
        let (shape, heard) = encoded["last_hidden_state"].try_extract_tensor::<f32>()?;
        let heard_shape = [1usize, shape[1] as usize, shape[2] as usize];

        let mut memory: Vec<(String, DynValue)> = Vec::with_capacity(self.memory.len());
        for (name, shape) in &self.memory {
            memory.push((name.clone(), Tensor::<f32>::new(&Allocator::default(), *shape)?.into_dyn()));
        }
        let mut input = self.prompt.clone();
        let mut ids: Vec<usize> = Vec::new();
        while ids.len() < MAX_TOKENS {
            let mut inputs: Vec<(Cow<str>, SessionInputValue)> = vec![
                ("input_ids".into(), TensorRef::from_array_view(([1usize, input.len()], input.as_slice()))?.into()),
                ("encoder_hidden_states".into(), TensorRef::from_array_view((heard_shape, heard))?.into()),
            ];
            inputs.extend(memory.drain(..).map(|(name, value)| (name.into(), value.into())));
            let mut outputs = self.decoder.run(inputs)?;
            let token = {
                let (_, logits) = outputs["logits"].try_extract_tensor::<f32>()?;
                argmax(&logits[logits.len() - self.vocab.len()..])
            };
            if token == self.end {
                break;
            }
            ids.push(token);
            for (name, _) in &self.memory {
                let kept = outputs
                    .remove(name.replace("past_key_values.", "present."))
                    .ok_or("unexpected decoder output")?;
                memory.push((name.clone(), kept));
            }
            input = vec![token as i64];
        }
        Ok(join_tokens(&self.vocab, &ids))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tokens_and_bytes_become_text() {
        let json = r#"{"added_tokens":[{"id":0,"content":"<|en|>"}],
            "model":{"vocab":{"▁caf":1,"<0xC3>":2,"<0xA9>":3,"▁now":4,".":5}}}"#;
        let vocab = load_vocab(json).unwrap();
        assert_eq!(join_tokens(&vocab, &[0, 1, 2, 3, 4, 5]), "café now.");
        assert_eq!(join_tokens(&vocab, &[]), "");
    }
}
