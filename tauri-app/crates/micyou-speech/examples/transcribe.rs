//! `transcribe [--gpu] <model dir> <16 kHz mono 16-bit wav>...`: prints
//! "file<TAB>audio seconds<TAB>milliseconds<TAB>text" per file.
use micyou_speech::engine::{Device, Engine};

fn main() {
    let mut args: Vec<String> = std::env::args().skip(1).collect();
    let gpu = args.first().is_some_and(|a| a == "--gpu");
    if gpu {
        args.remove(0);
    }
    let device = if gpu { Device::Gpu } else { Device::Cpu };
    let started = std::time::Instant::now();
    let mut engine = Engine::load(std::path::Path::new(&args[0]), device).expect("load");
    eprintln!("loaded in {} ms on {device:?}", started.elapsed().as_millis());
    for path in &args[1..] {
        let bytes = std::fs::read(path).expect("read");
        let data = bytes.windows(4).position(|w| w == b"data").expect("wav") + 8;
        let samples: Vec<f32> = bytes[data..]
            .chunks_exact(2)
            .map(|b| i16::from_le_bytes([b[0], b[1]]) as f32 / 32768.0)
            .collect();
        let started = std::time::Instant::now();
        let text = engine.transcribe(&samples).expect("transcribe");
        println!(
            "{path}\t{:.2}\t{}\t{text}",
            samples.len() as f32 / 16_000.0,
            started.elapsed().as_millis()
        );
    }
}
