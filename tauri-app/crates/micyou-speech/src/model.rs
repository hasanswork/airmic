//! The speech models' files and their download.
//!
//! Parakeet TDT 0.6B v2 by NVIDIA (CC-BY-4.0), in the ONNX export by istupakov,
//! and Cohere Transcribe 2 and 2 Nano by Cohere Labs (Apache 2.0), in the ONNX
//! exports by onnx-community. The revisions are pinned and every file is
//! checked by its hash.

use sha2::{Digest, Sha256};
use std::fs;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};

const PARAKEET: &str = "https://huggingface.co/istupakov/parakeet-tdt-0.6b-v2-onnx/resolve/13288b36e8b7a7e90d46f10cae60d9c5ec7b1d45";

const NANO: &str = "https://huggingface.co/onnx-community/cohere-transcribe-2.0-nano-ONNX/resolve/772ddbc4c50b683b944afd58dc48e1bbc9040797";
const LARGE: &str = "https://huggingface.co/onnx-community/cohere-transcribe-2.0-ONNX/resolve/03597dd031704c6ca168d70cfe7026176dd952b5";

/// The models to choose from.
#[derive(Clone, Copy, Debug, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum Model {
    Parakeet,
    CohereNano,
    CohereLarge,
}

impl Model {
    pub const ALL: [Model; 3] = [Model::Parakeet, Model::CohereNano, Model::CohereLarge];

    /// Where its files are. Parakeet came first and has no folder of its own.
    pub fn dir(self, base: &Path) -> PathBuf {
        match self {
            Model::Parakeet => base.to_path_buf(),
            Model::CohereNano => base.join("cohere-2-nano"),
            Model::CohereLarge => base.join("cohere-2"),
        }
    }
}

/// 8-bit version, made for processors.
pub const ENCODER_CPU: &str = "encoder-model.int8.onnx";
/// 16-bit version, made for graphics cards.
pub const ENCODER_GPU: &str = "encoder-model.fp16.onnx";
pub const DECODER: &str = "decoder_joint-model.int8.onnx";
pub const PREPROCESSOR: &str = "nemo128.onnx";
pub const VOCAB: &str = "vocab.txt";
/// Cohere's, for processors and graphics cards alike.
pub const COHERE_ENCODER: &str = "encoder_model_q4.onnx";
pub const COHERE_DECODER: &str = "decoder_model_merged_q4.onnx";
pub const COHERE_VOCAB: &str = "tokenizer.json";

struct File {
    /// Its address is `from`/`folder``name`.
    from: &'static str,
    folder: &'static str,
    name: &'static str,
    size: u64,
    sha256: &'static str,
}

/// Turns sound into the features both kinds of model listen to.
const PREPROCESSOR_FILE: File = File {
    from: PARAKEET,
    folder: "",
    name: PREPROCESSOR,
    size: 138_778,
    sha256: "52a876971ab68a567d3654ae5790234601146ca2808381204e00fdc5b99a3c07",
};
const SHARED: [File; 3] = [
    File {
    from: PARAKEET,
    folder: "",
    name: VOCAB,
        size: 9_384,
        sha256: "ec182b70dd42113aff6c5372c75cac58c952443eb22322f57bbd7f53977d497d",
    },
    PREPROCESSOR_FILE,
    File {
    from: PARAKEET,
    folder: "",
    name: DECODER,
        size: 9_716_793,
        sha256: "097d6c656ab40d266b8030c369a4d836934cb7f3aaea7b8827a37784a1b6ee19",
    },
];
const CPU: File = File {
    from: PARAKEET,
    folder: "",
    name: ENCODER_CPU,
    size: 636_386_400,
    sha256: "4aa078000b297e76b2620d1d07becfb1fd612971845fd3e27fcca35e9114d89d",
};
const GPU: File = File {
    from: PARAKEET,
    folder: "",
    name: ENCODER_GPU,
    size: 1_393_389_769,
    sha256: "3068105720c871cf31cf00230311fb545e0382c40f9c626d5308213ca75dd4a0",
};
const NANO_FILES: [File; 6] = [
    PREPROCESSOR_FILE,
    File {
        from: NANO,
        folder: "",
        name: COHERE_VOCAB,
        size: 1_816_684,
        sha256: "e1d0e811976d86979b8d4320d26b52c626b45588b1d9bb39846613bdb054fee5",
    },
    File {
        from: NANO,
        folder: "onnx/",
        name: COHERE_DECODER,
        size: 231_730,
        sha256: "4cfefda868de8c21a6dc61f1b02866fa9a6a2a6adc665f3fa2ed7d7d4aae2a87",
    },
    File {
        from: NANO,
        folder: "onnx/",
        name: "decoder_model_merged_q4.onnx_data",
        size: 119_590_912,
        sha256: "f16753ba8f7be5743b85430768d2f956aee6cf88bd16ca858e2234488a385a67",
    },
    File {
        from: NANO,
        folder: "onnx/",
        name: COHERE_ENCODER,
        size: 963_817,
        sha256: "785079b9d128be0c60875457f9d532d54a3877f9872a508618951c5806341030",
    },
    File {
        from: NANO,
        folder: "onnx/",
        name: "encoder_model_q4.onnx_data",
        size: 423_022_036,
        sha256: "455bd3e0856f847048a851f46bdbd1ae1b4e270ba2b1f0e9268bfc94a5e4cfaa",
    },
];
const LARGE_FILES: [File; 7] = [
    PREPROCESSOR_FILE,
    File {
        from: LARGE,
        folder: "",
        name: COHERE_VOCAB,
        size: 1_816_684,
        sha256: "e1d0e811976d86979b8d4320d26b52c626b45588b1d9bb39846613bdb054fee5",
    },
    File {
        from: LARGE,
        folder: "onnx/",
        name: COHERE_DECODER,
        size: 455_346,
        sha256: "3feaf38843453f8d214ebfa74fe71fae1f2e34bdbc1a42a4568f53ff6599fb7d",
    },
    File {
        from: LARGE,
        folder: "onnx/",
        name: "decoder_model_merged_q4.onnx_data",
        size: 161_583_104,
        sha256: "02df5f34e56c9df9731cb07df306f28893d20eeb0f6a605296be9084b0792e3c",
    },
    File {
        from: LARGE,
        folder: "onnx/",
        name: COHERE_ENCODER,
        size: 2_067_265,
        sha256: "34dbbc4dff74a1cf1e419f65494bad993953e125fa385cf9f32cf12a008773bf",
    },
    File {
        from: LARGE,
        folder: "onnx/",
        name: "encoder_model_q4.onnx_data",
        size: 1_073_694_164,
        sha256: "6e94aa110c11a693595ddbd338454807fb67af1b7c7d4f3113008b278bd3422f",
    },
    File {
        from: LARGE,
        folder: "onnx/",
        name: "encoder_model_q4.onnx_data_1",
        size: 1_047_756_800,
        sha256: "8b083a54bbb5f4acdb043a2465b09b1c3a9fa11807f6bf5d629ba82eeb06f5e7",
    },
];

/// Only Parakeet has a version of its own for graphics cards.
fn files(model: Model, gpu: bool) -> Vec<&'static File> {
    match model {
        Model::Parakeet => SHARED.iter().chain([if gpu { &GPU } else { &CPU }]).collect(),
        Model::CohereNano => NANO_FILES.iter().collect(),
        Model::CohereLarge => LARGE_FILES.iter().collect(),
    }
}

/// Bytes the whole model takes.
pub fn size(model: Model, gpu: bool) -> u64 {
    files(model, gpu).iter().map(|file| file.size).sum()
}

fn complete(dir: &Path, file: &File) -> bool {
    fs::metadata(dir.join(file.name)).is_ok_and(|m| m.len() == file.size)
}

/// Files only get their final name after the hash matched, so name and size
/// are enough here.
pub fn installed(base: &Path, model: Model, gpu: bool) -> bool {
    let dir = model.dir(base);
    files(model, gpu).into_iter().all(|file| complete(&dir, file))
}

/// Fetch what is missing. `progress` gets (bytes done, bytes in total). An
/// interrupted download continues where it stopped.
pub fn download(
    base: &Path,
    model: Model,
    gpu: bool,
    cancel: &AtomicBool,
    progress: impl FnMut(u64, u64),
) -> Result<(), String> {
    download_files(&model.dir(base), &files(model, gpu), cancel, progress)
}

fn download_files(
    dir: &Path,
    files: &[&File],
    cancel: &AtomicBool,
    mut progress: impl FnMut(u64, u64),
) -> Result<(), String> {
    fs::create_dir_all(dir).map_err(|e| format!("cannot create {}: {e}", dir.display()))?;
    let total = files.iter().map(|f| f.size).sum();
    let client = reqwest::blocking::Client::builder()
        .connect_timeout(std::time::Duration::from_secs(20))
        // Limits silence between two reads, not the whole download.
        .timeout(None)
        .build()
        .map_err(|e| e.to_string())?;
    let mut before = 0;
    for file in files {
        if !complete(dir, file) {
            let mut tries = 0;
            loop {
                match fetch(&client, dir, file, cancel, &mut |n| progress(before + n, total)) {
                    Ok(()) => break,
                    Err(e) if cancel.load(Ordering::Relaxed) => return Err(e),
                    Err(e) if tries < 4 => {
                        tries += 1;
                        log::warn!("[Dictation] download of {} stopped, trying again: {e}", file.name);
                        std::thread::sleep(std::time::Duration::from_secs(2 * tries));
                    }
                    Err(e) => return Err(e),
                }
            }
        }
        before += file.size;
        progress(before, total);
    }
    Ok(())
}

fn fetch(
    client: &reqwest::blocking::Client,
    dir: &Path,
    file: &File,
    cancel: &AtomicBool,
    progress: &mut dyn FnMut(u64),
) -> Result<(), String> {
    let part = dir.join(format!("{}.part", file.name));
    let mut hasher = Sha256::new();
    let mut buffer = vec![0u8; 256 * 1024];
    let mut done = 0u64;
    // Hash what an earlier try left behind.
    if let Ok(mut existing) = fs::File::open(&part) {
        loop {
            let n = existing.read(&mut buffer).map_err(|e| e.to_string())?;
            if n == 0 {
                break;
            }
            hasher.update(&buffer[..n]);
            done += n as u64;
        }
    }
    if done > file.size {
        done = 0;
    }
    if done < file.size {
        let mut request = client.get(format!("{}/{}{}", file.from, file.folder, file.name));
        if done > 0 {
            request = request.header("Range", format!("bytes={done}-"));
        }
        let mut response = request
            .send()
            .and_then(|r| r.error_for_status())
            .map_err(|e| format!("download failed: {e}"))?;
        if response.status().as_u16() != 206 {
            // The server sends the file from the start.
            done = 0;
        }
        if done == 0 {
            hasher = Sha256::new();
        }
        let mut out = fs::OpenOptions::new()
            .create(true)
            .write(true)
            .append(done > 0)
            .truncate(done == 0)
            .open(&part)
            .map_err(|e| format!("cannot write {}: {e}", part.display()))?;
        loop {
            if cancel.load(Ordering::Relaxed) {
                return Err("cancelled".into());
            }
            let n = response
                .read(&mut buffer)
                .map_err(|e| format!("download failed: {e}"))?;
            if n == 0 {
                break;
            }
            out.write_all(&buffer[..n])
                .map_err(|e| format!("cannot write {}: {e}", part.display()))?;
            hasher.update(&buffer[..n]);
            done += n as u64;
            progress(done);
        }
        out.sync_all().map_err(|e| e.to_string())?;
    }
    if done < file.size {
        return Err("the connection closed early".into());
    }
    let hash: String = hasher.finalize().iter().map(|b| format!("{b:02x}")).collect();
    if hash != file.sha256 {
        let _ = fs::remove_file(&part);
        return Err(format!("{} arrived damaged", file.name));
    }
    fs::rename(&part, dir.join(file.name)).map_err(|e| e.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{BufRead, BufReader};
    use std::net::TcpListener;

    const BODY: &[u8] = b"hello speech model";
    const FILE: File = File {
        from: "",
        folder: "",
        name: "m.bin",
        size: 18,
        sha256: "",
    };

    /// Serves BODY; the first answer breaks off after 5 bytes.
    fn serve() -> &'static str {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let base = format!("http://{}", listener.local_addr().unwrap());
        std::thread::spawn(move || {
            for (i, stream) in listener.incoming().enumerate() {
                let mut stream = stream.unwrap();
                let mut from = 0;
                for line in BufReader::new(stream.try_clone().unwrap()).lines() {
                    let line = line.unwrap().to_lowercase();
                    if let Some(range) = line.strip_prefix("range: bytes=") {
                        from = range.trim_end_matches('-').parse().unwrap();
                    }
                    if line.is_empty() {
                        break;
                    }
                }
                let status = if from > 0 { "206 Partial Content" } else { "200 OK" };
                let rest = &BODY[from..];
                let send = if i == 0 { &rest[..5] } else { rest };
                write!(stream, "HTTP/1.1 {status}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", rest.len()).unwrap();
                stream.write_all(send).unwrap();
            }
        });
        Box::leak(base.into_boxed_str())
    }

    fn hash() -> &'static str {
        let hex: String = Sha256::digest(BODY).iter().map(|b| format!("{b:02x}")).collect();
        Box::leak(hex.into_boxed_str())
    }

    #[test]
    fn a_broken_download_continues_and_is_checked() {
        let dir = std::env::temp_dir().join(format!("airmic-dl-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        let file = File { from: serve(), sha256: hash(), ..FILE };
        let mut last = (0, 0);
        download_files(&dir, &[&file], &AtomicBool::new(false), |d, t| last = (d, t)).unwrap();
        assert_eq!(fs::read(dir.join("m.bin")).unwrap(), BODY);
        assert_eq!(last, (18, 18));
        assert!(complete(&dir, &file) && !dir.join("m.bin.part").exists());
        fs::remove_dir_all(&dir).unwrap();
    }
}
