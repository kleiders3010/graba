//! The recordings on this device: one folder each under `<root>/rec/<id>/` with `audio.wav`, `meta.json` and
//! `text.json`. Deleting moves the folder to `<root>/trash/` (Undo puts it back); the trash is emptied on start.
use std::fs;
use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};

use crate::transcript::Transcript;
use crate::{audio, Error};

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct Meta {
    pub title: String,
    /// When recording started (or the file was imported), ms since 1970.
    pub created_ms: i64,
    /// Places the person marked while recording (ms into the recording).
    #[serde(default)]
    pub marks: Vec<u64>,
    /// The language picked for transcription ("" = find it out).
    #[serde(default)]
    pub lang: String,
    /// The file this came from, when imported (its name only).
    #[serde(default)]
    pub from_file: String,
}

pub struct Library {
    root: PathBuf,
}

/// Ids are made by the app from the clock and a random part; anything else is refused (they become folder names).
pub fn valid_id(id: &str) -> bool {
    (8..=40).contains(&id.len()) && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-')
}

fn clean_title(s: &str) -> String {
    let t: String = s.chars().filter(|c| !c.is_control() && !matches!(*c, '\u{200b}'..='\u{200f}' | '\u{202a}'..='\u{202e}' | '\u{2066}'..='\u{2069}')).collect();
    let t = t.split_whitespace().collect::<Vec<_>>().join(" ");
    t.chars().take(120).collect()
}

fn write_atomic(path: &Path, bytes: &[u8]) -> Result<(), Error> {
    let tmp = path.with_extension("tmp");
    fs::write(&tmp, bytes)?;
    fs::rename(&tmp, path)?;
    Ok(())
}

impl Library {
    pub fn open(root: &Path) -> Result<Self, Error> {
        fs::create_dir_all(root.join("rec"))?;
        Ok(Self { root: root.to_path_buf() })
    }

    pub fn dir(&self, id: &str) -> Result<PathBuf, Error> {
        if !valid_id(id) {
            return Err(Error::NoSuch);
        }
        Ok(self.root.join("rec").join(id))
    }

    pub fn audio(&self, id: &str) -> Result<PathBuf, Error> {
        Ok(self.dir(id)?.join("audio.wav"))
    }

    /// A new, empty recording folder (the writer fills `audio.wav`).
    pub fn create(&self, id: &str, meta: &Meta) -> Result<PathBuf, Error> {
        let d = self.dir(id)?;
        if d.exists() {
            return Err(Error::Exists);
        }
        fs::create_dir_all(&d)?;
        self.set_meta(id, meta)?;
        Ok(d.join("audio.wav"))
    }

    /// Every recording, newest first. A folder without sound (a recording that never got a block) is skipped.
    pub fn list(&self) -> Result<Vec<(String, Meta)>, Error> {
        let mut out = vec![];
        for e in fs::read_dir(self.root.join("rec"))? {
            let e = e?;
            let id = e.file_name().to_string_lossy().to_string();
            if !valid_id(&id) || !e.path().join("audio.wav").is_file() {
                continue;
            }
            out.push((id.clone(), self.meta(&id).unwrap_or_default()));
        }
        out.sort_by(|a, b| b.1.created_ms.cmp(&a.1.created_ms).then(b.0.cmp(&a.0)));
        Ok(out)
    }

    pub fn meta(&self, id: &str) -> Result<Meta, Error> {
        let b = fs::read(self.dir(id)?.join("meta.json"))?;
        let mut m: Meta = serde_json::from_slice(&b).map_err(|_| Error::Damaged)?;
        m.title = clean_title(&m.title);
        m.marks.truncate(10_000);
        Ok(m)
    }

    pub fn set_meta(&self, id: &str, m: &Meta) -> Result<(), Error> {
        let mut m = m.clone();
        m.title = clean_title(&m.title);
        let b = serde_json::to_vec(&m).map_err(|_| Error::Damaged)?;
        write_atomic(&self.dir(id)?.join("meta.json"), &b)
    }

    pub fn transcript(&self, id: &str) -> Result<Transcript, Error> {
        match fs::read(self.dir(id)?.join("text.json")) {
            Ok(b) => {
                let mut t: Transcript = serde_json::from_slice(&b).map_err(|_| Error::Damaged)?;
                t.segments.retain(|s| s.end_ms >= s.start_ms);
                for s in &mut t.segments {
                    s.text = crate::transcript::clean(&s.text);
                }
                Ok(t)
            }
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(Transcript::default()),
            Err(e) => Err(e.into()),
        }
    }

    pub fn set_transcript(&self, id: &str, t: &Transcript) -> Result<(), Error> {
        let b = serde_json::to_vec(t).map_err(|_| Error::Damaged)?;
        write_atomic(&self.dir(id)?.join("text.json"), &b)
    }

    pub fn millis(&self, id: &str) -> Result<u64, Error> {
        audio::wav_millis(&self.audio(id)?)
    }

    /// Moves a recording to the trash (Undo: [`Library::restore`]).
    pub fn delete(&self, id: &str) -> Result<(), Error> {
        let d = self.dir(id)?;
        let t = self.root.join("trash");
        fs::create_dir_all(&t)?;
        let to = t.join(id);
        if to.exists() {
            fs::remove_dir_all(&to)?;
        }
        fs::rename(d, to)?;
        Ok(())
    }

    pub fn restore(&self, id: &str) -> Result<(), Error> {
        let from = self.root.join("trash").join(id);
        if !valid_id(id) || !from.is_dir() {
            return Err(Error::NoSuch);
        }
        fs::rename(from, self.dir(id)?)?;
        Ok(())
    }

    /// Really removes what was deleted (on start, and when the Undo time is over).
    pub fn empty_trash(&self) -> Result<(), Error> {
        let t = self.root.join("trash");
        if t.is_dir() {
            fs::remove_dir_all(&t)?;
        }
        Ok(())
    }

    /// Search over every transcript and title: (id, segment index or -1 for a title hit).
    pub fn search(&self, query: &str) -> Result<Vec<(String, i64)>, Error> {
        let q = crate::transcript::fold(query);
        let mut out = vec![];
        if q.is_empty() {
            return Ok(out);
        }
        for (id, m) in self.list()? {
            if crate::transcript::fold(&m.title).contains(&q) {
                out.push((id.clone(), -1));
            }
            if let Ok(t) = self.transcript(&id) {
                for i in t.find(query) {
                    out.push((id.clone(), i as i64));
                    if out.len() >= 500 {
                        return Ok(out);
                    }
                }
            }
        }
        Ok(out)
    }

    /// Free space check before recording: bytes the folder's disk still has is the platform's job; this gives the
    /// size the recordings take.
    pub fn bytes_used(&self) -> u64 {
        fn walk(p: &Path) -> u64 {
            fs::read_dir(p).map(|r| r.flatten().map(|e| if e.path().is_dir() { walk(&e.path()) } else { e.metadata().map(|m| m.len()).unwrap_or(0) }).sum()).unwrap_or(0)
        }
        walk(&self.root.join("rec"))
    }
}
