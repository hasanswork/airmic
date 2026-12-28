/*
 * MicYou — Turns your Android device into a high-quality PC microphone.
 * Copyright (C) 2026 LanRhyme <https://github.com/MicYou-Dev/MicYou>
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version, with the MicYou Plugin Exception.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 */

//! AirMic: the phone's own sound, played on this PC while its screen is shown here.

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::{FromSample, SampleFormat, SizedSample};
use std::collections::VecDeque;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::Duration;

const RATE: usize = 48_000;
/// Enough to ride out ordinary Wi-Fi; more would let the sound trail the picture.
const START: usize = RATE * 80 / 1000;
const MOST: usize = RATE * 300 / 1000;
pub const STEP: i32 = 5;

struct Inner {
    queue: VecDeque<[f32; 2]>,
    playing: bool,
    /// Where between two frames the speaker is, when it runs at another rate.
    part: f32,
    volume: i32,
    muted: bool,
    /// The loudness reached so far; it glides, because a jump clicks.
    gain: f32,
}

/// Sound that came in and the volume chosen here; the speaker takes from it.
pub struct Feed(Mutex<Inner>);

impl Default for Feed {
    fn default() -> Self {
        Self(Mutex::new(Inner { queue: VecDeque::new(), playing: false, part: 0.0, volume: 100, muted: false, gain: 1.0 }))
    }
}

impl Feed {
    fn lock(&self) -> MutexGuard<'_, Inner> {
        self.0.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    /// Percent; 0 when muted.
    pub fn volume(&self) -> i32 {
        let inner = self.lock();
        if inner.muted { 0 } else { inner.volume }
    }

    pub fn set_volume(&self, percent: i32) {
        let mut inner = self.lock();
        inner.volume = percent.clamp(0, 100);
        inner.muted = false;
    }

    pub fn step(&self, direction: i32) {
        let volume = self.volume();
        self.set_volume(volume + direction.signum() * STEP);
    }

    pub fn set_muted(&self, muted: bool) {
        let mut inner = self.lock();
        inner.muted = muted;
        if !muted && inner.volume == 0 {
            inner.volume = 30;
        }
    }

    /// Stereo, 48 kHz, 16-bit little-endian.
    pub fn push(&self, pcm: &[u8]) {
        let mut inner = self.lock();
        inner.queue.extend(pcm.chunks_exact(4).map(|f| {
            [i16::from_le_bytes([f[0], f[1]]), i16::from_le_bytes([f[2], f[3]])].map(|s| f32::from(s) / 32768.0)
        }));
        if inner.queue.len() > MOST {
            let extra = inner.queue.len() - START;
            inner.queue.drain(..extra);
        }
        if inner.queue.len() >= START {
            inner.playing = true;
        }
    }

    pub fn clear(&self) {
        let mut inner = self.lock();
        inner.queue.clear();
        inner.playing = false;
    }

    /// Fills the speaker's next stretch.
    pub fn pull<T: SizedSample + FromSample<f32>>(&self, out: &mut [T], channels: usize, rate: usize) {
        let mut inner = self.lock();
        // Too low to hear is off: loudness is not linear to the ear.
        let wanted = if inner.muted { 0.0 } else { (inner.volume as f32 / 100.0).powi(2) };
        let pace = RATE as f32 / rate as f32;
        for frame in out.chunks_mut(channels.max(1)) {
            inner.gain += (wanted - inner.gain) * 0.002;
            let mut now = [0.0; 2];
            if inner.playing {
                let (a, b) = (inner.queue.front().copied(), inner.queue.get(1).copied());
                match (a, b) {
                    (Some(a), Some(b)) => {
                        let part = inner.part;
                        now = [0, 1].map(|c| (a[c] + (b[c] - a[c]) * part) * inner.gain);
                        inner.part += pace;
                        while inner.part >= 1.0 {
                            inner.queue.pop_front();
                            inner.part -= 1.0;
                        }
                    }
                    _ => {
                        inner.queue.clear();
                        inner.playing = false;
                    }
                }
            }
            for (channel, sample) in frame.iter_mut().enumerate() {
                *sample = T::from_sample(match (channels, channel) {
                    (1, _) => (now[0] + now[1]) / 2.0,
                    (_, 0 | 1) => now[channel],
                    _ => 0.0,
                });
            }
        }
    }
}

/// The PC's usual speaker, followed when another one is chosen, until this is dropped.
pub struct Speaker(Arc<AtomicBool>);

impl Speaker {
    pub fn open(feed: Arc<Feed>) -> Self {
        let on = Arc::new(AtomicBool::new(true));
        let running = on.clone();
        // A sound stream has to stay on the thread that made it.
        std::thread::spawn(move || {
            while running.load(Ordering::Relaxed) {
                if let Err(e) = play(&feed, &running) {
                    log::warn!("[Phone] the phone's sound cannot be played: {e}");
                    std::thread::sleep(Duration::from_secs(1));
                }
            }
        });
        Self(on)
    }
}

impl Drop for Speaker {
    fn drop(&mut self) {
        self.0.store(false, Ordering::Relaxed);
    }
}

fn play(feed: &Arc<Feed>, running: &AtomicBool) -> Result<(), String> {
    let host = cpal::default_host();
    let device = host.default_output_device().ok_or("this PC has no speaker")?;
    let id = device.id().ok();
    let config = device.default_output_config().map_err(|e| e.to_string())?;
    let failed = Arc::new(AtomicBool::new(false));
    let stream = match config.sample_format() {
        SampleFormat::I16 => build::<i16>(&device, config.into(), feed, &failed),
        SampleFormat::I32 => build::<i32>(&device, config.into(), feed, &failed),
        SampleFormat::F32 => build::<f32>(&device, config.into(), feed, &failed),
        other => return Err(format!("unknown sound format {other:?}")),
    }?;
    stream.play().map_err(|e| e.to_string())?;
    log::info!("[Phone] the phone's sound is on this PC");
    let mut checked = 0;
    while running.load(Ordering::Relaxed) && !failed.load(Ordering::Relaxed) {
        std::thread::sleep(Duration::from_millis(100));
        checked += 1;
        if checked % 20 == 0 && host.default_output_device().and_then(|d| d.id().ok()) != id {
            break;
        }
    }
    Ok(())
}

fn build<T: SizedSample + FromSample<f32>>(
    device: &cpal::Device,
    config: cpal::StreamConfig,
    feed: &Arc<Feed>,
    failed: &Arc<AtomicBool>,
) -> Result<cpal::Stream, String> {
    let (feed, failed) = (feed.clone(), failed.clone());
    let (channels, rate) = (config.channels as usize, config.sample_rate as usize);
    device
        .build_output_stream(
            config,
            move |out: &mut [T], _: &cpal::OutputCallbackInfo| feed.pull(out, channels, rate),
            move |e| {
                log::warn!("[Phone] the speaker stopped: {e}");
                failed.store(true, Ordering::Relaxed);
            },
            None,
        )
        .map_err(|e| e.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn block(value: i16, frames: usize) -> Vec<u8> {
        [value.to_le_bytes(), value.to_le_bytes()].concat().repeat(frames)
    }

    #[test]
    fn waits_for_a_little_sound_then_plays_all_of_it() {
        let feed = Feed::default();
        let mut out = vec![0f32; 960];
        feed.push(&block(16384, START - 1));
        feed.pull(&mut out, 2, RATE);
        assert!(out.iter().all(|s| *s == 0.0));
        feed.push(&block(16384, 1));
        feed.pull(&mut out, 2, RATE);
        assert!(out.iter().all(|s| (*s - 0.5).abs() < 0.001));
    }

    #[test]
    fn old_sound_is_dropped() {
        let feed = Feed::default();
        feed.push(&block(1, MOST + 10));
        assert_eq!(feed.lock().queue.len(), START);
    }

    #[test]
    fn another_rate_takes_the_right_amount() {
        let feed = Feed::default();
        feed.push(&block(8192, 9600));
        let mut out = vec![0f32; 4410 * 6];
        feed.pull(&mut out, 6, 44_100);
        let left = feed.lock().queue.len();
        assert!((4795..=4805).contains(&left), "{left}");
        assert_eq!(out[2], 0.0);
    }

    #[test]
    fn volume_steps_and_mute() {
        let feed = Feed::default();
        feed.step(1);
        assert_eq!(feed.volume(), 100);
        feed.step(-1);
        assert_eq!(feed.volume(), 100 - STEP);
        feed.set_muted(true);
        assert_eq!(feed.volume(), 0);
        feed.push(&block(16384, 14_000));
        let mut out = vec![0f32; 20_000];
        feed.pull(&mut out, 2, RATE);
        assert!(out[19_999].abs() < 0.001);
        feed.set_muted(false);
        assert_eq!(feed.volume(), 100 - STEP);
    }
}
