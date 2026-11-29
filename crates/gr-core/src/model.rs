//! The speech models the app offers. The app downloads one (APP-RULES 253/254: size said first, progress, Cancel)
//! from Hugging Face's copy of whisper.cpp's files and keeps it only if its SHA-256 matches the one written here.
use std::io::Read;
use std::path::Path;

use sha2::{Digest, Sha256};

pub struct Model {
    pub key: &'static str,
    pub file: &'static str,
    pub bytes: u64,
    pub sha256: &'static str,
}

/// pinned: sizes and hashes of whisper.cpp's quantized multilingual files (huggingface.co/ggerganov/whisper.cpp), served
/// unchanged from our own release (github.com/kleiders3010/graba, models-1) so no third-party host is needed at run time.
pub const MODELS: &[Model] = &[
    Model { key: "base", file: "ggml-base-q5_1.bin", bytes: 59_707_625, sha256: "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898" },
    Model { key: "small", file: "ggml-small-q5_1.bin", bytes: 190_085_487, sha256: "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb" },
];

pub fn url(m: &Model) -> String {
    format!("https://github.com/kleiders3010/graba/releases/download/models-1/{}", m.file)
}

pub fn by_key(key: &str) -> Option<&'static Model> {
    MODELS.iter().find(|m| m.key == key)
}

/// True when `path` is exactly the model's file (size, then hash).
pub fn check(path: &Path, m: &Model) -> bool {
    let Ok(md) = std::fs::metadata(path) else { return false };
    if md.len() != m.bytes {
        return false;
    }
    let Ok(mut f) = std::fs::File::open(path) else { return false };
    let mut h = Sha256::new();
    let mut buf = vec![0u8; 1 << 20];
    loop {
        match f.read(&mut buf) {
            Ok(0) => break,
            Ok(n) => h.update(&buf[..n]),
            Err(_) => return false,
        }
    }
    let got: String = h.finalize().iter().map(|b| format!("{b:02x}")).collect();
    got == m.sha256
}
