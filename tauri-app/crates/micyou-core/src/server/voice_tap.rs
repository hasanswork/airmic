//! AirMic: a second listener on the phone's voice, used by dictation.
//!
//! The audio thread hands every decoded block over before sound processing,
//! which suits speech recognition better than the processed sound does.

use std::collections::VecDeque;
use std::sync::Mutex;
use std::time::{Duration, Instant};

pub const SAMPLE_RATE: usize = 48_000;
/// Kept from before the start, so the first syllable is not cut off.
const LEAD: usize = SAMPLE_RATE / 4;
/// Recording stops growing here (10 minutes).
const LIMIT: usize = 600 * SAMPLE_RATE;

#[derive(Default)]
struct Inner {
    recent: VecDeque<f32>,
    recording: Option<Vec<f32>>,
    last_block: Option<Instant>,
}

#[derive(Default)]
pub struct VoiceTap(Mutex<Inner>);

impl VoiceTap {
    fn lock(&self) -> std::sync::MutexGuard<'_, Inner> {
        self.0.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    /// One block of interleaved 48 kHz samples from the audio thread.
    pub(super) fn push(&self, samples: &[f32], channels: usize) {
        let mut inner = self.lock();
        let now = Instant::now();
        // Sound from before a gap does not belong to what comes now.
        if inner.last_block.is_none_or(|at| now - at > Duration::from_secs(1)) {
            inner.recent.clear();
        }
        inner.last_block = Some(now);
        let mono = samples
            .chunks_exact(channels.max(1))
            .map(|frame| frame.iter().sum::<f32>() / frame.len() as f32);
        if let Some(recording) = &mut inner.recording {
            let room = LIMIT.saturating_sub(recording.len());
            recording.extend(mono.take(room));
        } else {
            inner.recent.extend(mono);
            let extra = inner.recent.len().saturating_sub(LEAD);
            inner.recent.drain(..extra);
        }
    }

    /// Whether the phone sent sound within the last second.
    pub fn is_live(&self) -> bool {
        self.lock()
            .last_block
            .is_some_and(|at| at.elapsed() < Duration::from_secs(1))
    }

    pub fn start(&self) {
        let mut inner = self.lock();
        let lead: Vec<f32> = inner.recent.drain(..).collect();
        inner.recording = Some(lead);
    }

    /// The recording since [`Self::start`], mono at 48 kHz.
    pub fn stop(&self) -> Vec<f32> {
        self.lock().recording.take().unwrap_or_default()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_recording_starts_a_little_early_and_is_mono() {
        let tap = VoiceTap::default();
        assert!(!tap.is_live());
        tap.push(&vec![0.5; SAMPLE_RATE * 2], 2);
        assert!(tap.is_live());
        tap.start();
        tap.push(&[1.0, 0.0, 0.0, 1.0], 2);
        let recording = tap.stop();
        assert_eq!(recording.len(), LEAD + 2);
        assert_eq!(&recording[LEAD..], &[0.5, 0.5]);
        assert!(tap.stop().is_empty());
        // Nothing of the last recording leaks into the next one.
        tap.start();
        assert!(tap.stop().is_empty());
    }
}
