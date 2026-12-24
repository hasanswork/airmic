//! `transcribe [--get] [--gpu] [--nano|--large] <model dir> <16 kHz mono 16-bit wav>...`: prints
//! "file<TAB>audio seconds<TAB>milliseconds<TAB>text" per file.
use micyou_speech::engine::{Device, Engine};
use micyou_speech::model::Model;

fn main() {
    let mut args: Vec<String> = std::env::args().skip(1).collect();
    let mut flag = |name: &str| {
        let at = args.iter().position(|a| a == name);
        at.map(|at| args.remove(at)).is_some()
    };
    let get = flag("--get");
    let gpu = flag("--gpu");
    let model = match (flag("--nano"), flag("--large")) {
        (true, _) => Model::CohereNano,
        (_, true) => Model::CohereLarge,
        _ => Model::Parakeet,
    };
    let device = if gpu { Device::Gpu } else { Device::Cpu };
    if get {
        // As the app does it, addresses and hashes included.
        let go_on = std::sync::atomic::AtomicBool::new(false);
        micyou_speech::model::download(std::path::Path::new(&args[0]), model, gpu, &go_on, |_, _| {}).expect("download");
    }
    let started = std::time::Instant::now();
    let mut engine = Engine::load(std::path::Path::new(&args[0]), model, device).expect("load");
    engine.check().expect("check");
    eprintln!("{model:?} loaded in {} ms on {device:?}", started.elapsed().as_millis());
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
