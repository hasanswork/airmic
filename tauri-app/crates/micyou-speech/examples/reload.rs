//! `reload <model dir>`: loads the model, drops it and loads it again, as
//! switching dictation off and on does.
use micyou_speech::engine::{Device, Engine, SAMPLE_RATE};
use micyou_speech::model::Model;

fn main() {
    let dir = std::env::args().nth(1).expect("model dir");
    for round in 1..=3 {
        let mut engine = Engine::load(std::path::Path::new(&dir), Model::Parakeet, Device::Cpu)
            .unwrap_or_else(|e| panic!("load {round}: {e}"));
        engine.transcribe(&vec![0.0; SAMPLE_RATE]).unwrap_or_else(|e| panic!("run {round}: {e}"));
        println!("round {round} fine");
        drop(engine);
        // The graphics card in between, whether this machine has one or not.
        let gpu = Engine::load(std::path::Path::new(&dir), Model::Parakeet, Device::Gpu);
        println!("graphics card: {}", gpu.err().map_or("loaded".into(), |e| e.to_string()));
    }
}
