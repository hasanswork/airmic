//! The speech model's files and their download.
//!
//! Parakeet TDT 0.6B v2 by NVIDIA (CC-BY-4.0), in the ONNX export by
//! istupakov. The revision is pinned and every file is checked by its hash.

use sha2::{Digest, Sha256};
use std::fs;
use std::io::{Read, Write};
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};

const BASE: &str = "https://huggingface.co/istupakov/parakeet-tdt-0.6b-v2-onnx/resolve/13288b36e8b7a7e90d46f10cae60d9c5ec7b1d45";

/// 8-bit version, made for processors.
pub const ENCODER_CPU: &str = "encoder-model.int8.onnx";
/// 16-bit version, made for graphics cards.
pub const ENCODER_GPU: &str = "encoder-model.fp16.onnx";
pub const DECODER: &str = "decoder_joint-model.int8.onnx";
pub const PREPROCESSOR: &str = "nemo128.onnx";
pub const VOCAB: &str = "vocab.txt";

struct File {
    name: &'static str,
    size: u64,
    sha256: &'static str,
}

const SHARED: [File; 3] = [
    File {
        name: VOCAB,
        size: 9_384,
        sha256: "ec182b70dd42113aff6c5372c75cac58c952443eb22322f57bbd7f53977d497d",
    },
    File {
        name: PREPROCESSOR,
        size: 138_778,
        sha256: "52a876971ab68a567d3654ae5790234601146ca2808381204e00fdc5b99a3c07",
    },
    File {
        name: DECODER,
        size: 9_716_793,
        sha256: "097d6c656ab40d266b8030c369a4d836934cb7f3aaea7b8827a37784a1b6ee19",
    },
];
const CPU: File = File {
    name: ENCODER_CPU,
    size: 636_386_400,
    sha256: "4aa078000b297e76b2620d1d07becfb1fd612971845fd3e27fcca35e9114d89d",
};
const GPU: File = File {
    name: ENCODER_GPU,
    size: 1_393_389_769,
    sha256: "3068105720c871cf31cf00230311fb545e0382c40f9c626d5308213ca75dd4a0",
};

fn files(gpu: bool) -> impl Iterator<Item = &'static File> {
    SHARED.iter().chain(std::iter::once(if gpu { &GPU } else { &CPU }))
}

fn complete(dir: &Path, file: &File) -> bool {
    fs::metadata(dir.join(file.name)).is_ok_and(|m| m.len() == file.size)
}

/// Files only get their final name after the hash matched, so name and size
/// are enough here.
pub fn installed(dir: &Path, gpu: bool) -> bool {
    files(gpu).all(|file| complete(dir, file))
}

/// Fetch what is missing. `progress` gets (bytes done, bytes in total). An
/// interrupted download continues where it stopped.
pub fn download(
    dir: &Path,
    gpu: bool,
    cancel: &AtomicBool,
    progress: impl FnMut(u64, u64),
) -> Result<(), String> {
    download_from(BASE, dir, files(gpu), cancel, progress)
}

fn download_from<'a>(
    base: &str,
    dir: &Path,
    files: impl Iterator<Item = &'a File>,
    cancel: &AtomicBool,
    mut progress: impl FnMut(u64, u64),
) -> Result<(), String> {
    fs::create_dir_all(dir).map_err(|e| format!("cannot create {}: {e}", dir.display()))?;
    let files: Vec<&File> = files.collect();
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
                match fetch(&client, base, dir, file, cancel, &mut |n| progress(before + n, total)) {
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
    base: &str,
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
        let mut request = client.get(format!("{base}/{}", file.name));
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
        name: "m.bin",
        size: 18,
        sha256: "",
    };

    /// Serves BODY; the first answer breaks off after 5 bytes.
    fn serve() -> String {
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
        base
    }

    fn hash() -> &'static str {
        let hex: String = Sha256::digest(BODY).iter().map(|b| format!("{b:02x}")).collect();
        Box::leak(hex.into_boxed_str())
    }

    #[test]
    fn a_broken_download_continues_and_is_checked() {
        let dir = std::env::temp_dir().join(format!("airmic-dl-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        let file = File { sha256: hash(), ..FILE };
        let mut last = (0, 0);
        download_from(&serve(), &dir, [&file].into_iter(), &AtomicBool::new(false), |d, t| last = (d, t)).unwrap();
        assert_eq!(fs::read(dir.join("m.bin")).unwrap(), BODY);
        assert_eq!(last, (18, 18));
        assert!(complete(&dir, &file) && !dir.join("m.bin.part").exists());
        fs::remove_dir_all(&dir).unwrap();
    }
}
