//! Kotlin bridge (UniFFI) for Graba. Every call blocks: the app runs them off the main thread. Recording blocks come
//! in from the platform's microphone code; speech-to-text runs whisper.cpp one chunk per call.
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

use gr_core::store::{Library, Meta};

uniffi::setup_scaffolding!();

#[derive(Debug, PartialEq, Eq, thiserror::Error, uniffi::Error)]
pub enum GrError {
    #[error("not a sound file Graba can read")]
    NotAudio,
    #[error("no such recording")]
    NoSuch,
    #[error("the saved file can't be read")]
    Damaged,
    #[error("too long for one recording")]
    TooLong,
    #[error("stopped")]
    Stopped,
    #[error("speech model missing or wrong: {why}")]
    NoModel { why: String },
    #[error("speech engine failed: {why}")]
    Engine { why: String },
    /// Disk full, no permission, the file vanished.
    #[error("file problem: {why}")]
    Disk { why: String },
}

impl From<gr_core::Error> for GrError {
    fn from(e: gr_core::Error) -> Self {
        use gr_core::Error as E;
        match e {
            E::Io(e) => GrError::Disk { why: e.kind().to_string() },
            E::NotAudio => GrError::NotAudio,
            E::NoSuch | E::Exists => GrError::NoSuch,
            E::Damaged => GrError::Damaged,
            E::TooLong => GrError::TooLong,
            E::Stopped => GrError::Stopped,
            E::NoModel(why) => GrError::NoModel { why },
            E::Engine(why) => GrError::Engine { why },
        }
    }
}

type R<T> = Result<T, GrError>;

#[derive(Clone, Debug, uniffi::Record)]
pub struct RecInfo {
    pub id: String,
    pub title: String,
    pub created_ms: i64,
    pub duration_ms: u64,
    pub marks: Vec<u64>,
    pub lang: String,
    /// How far the words go (ms); equal to duration when the transcript is complete.
    pub text_done_ms: u64,
    pub words: u32,
    pub from_file: String,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct Seg {
    pub start_ms: u64,
    pub end_ms: u64,
    pub text: String,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct Hit {
    pub id: String,
    /// -1 when the title matched.
    pub seg: i64,
    pub at_ms: u64,
    pub text: String,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct ModelInfo {
    pub key: String,
    pub file: String,
    pub bytes: u64,
    pub url: String,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct StepInfo {
    pub done_ms: u64,
    pub total_ms: u64,
    pub finished: bool,
    pub lang: String,
}

/// Told how far a long job got (0..1); returns false to stop it.
#[uniffi::export(with_foreign)]
pub trait Progress: Send + Sync {
    fn on(&self, share: f32) -> bool;
}

#[uniffi::export]
pub fn models() -> Vec<ModelInfo> {
    gr_core::model::MODELS.iter().map(|m| ModelInfo { key: m.key.into(), file: m.file.into(), bytes: m.bytes, url: gr_core::model::url(m) }).collect()
}

/// True when the file is exactly that model (size and SHA-256).
#[uniffi::export]
pub fn model_ok(path: String, key: String) -> bool {
    gr_core::model::by_key(&key).map(|m| gr_core::model::check(std::path::Path::new(&path), m)).unwrap_or(false)
}

#[uniffi::export]
pub fn clock(ms: u64) -> String {
    gr_core::transcript::clock(ms, false)
}

#[derive(uniffi::Object)]
pub struct Recordings {
    lib: Library,
}

fn info(lib: &Library, id: &str, m: Meta) -> RecInfo {
    let t = lib.transcript(id).unwrap_or_default();
    RecInfo {
        id: id.into(),
        title: m.title,
        created_ms: m.created_ms,
        duration_ms: lib.millis(id).unwrap_or(0),
        marks: m.marks,
        lang: if m.lang.is_empty() { t.lang.clone() } else { m.lang },
        text_done_ms: t.done_ms,
        words: t.segments.iter().map(|s| s.text.split_whitespace().count() as u32).sum(),
        from_file: m.from_file,
    }
}

#[uniffi::export]
impl Recordings {
    #[uniffi::constructor]
    pub fn open(root: String) -> R<Arc<Self>> {
        Ok(Arc::new(Self { lib: Library::open(&PathBuf::from(root))? }))
    }

    pub fn list(&self) -> R<Vec<RecInfo>> {
        Ok(self.lib.list()?.into_iter().map(|(id, m)| info(&self.lib, &id, m)).collect())
    }

    pub fn get(&self, id: String) -> R<RecInfo> {
        let m = self.lib.meta(&id)?;
        Ok(info(&self.lib, &id, m))
    }

    /// A new recording's folder; returns the path its sound goes to.
    pub fn create(&self, id: String, title: String, created_ms: i64, lang: String) -> R<String> {
        let p = self.lib.create(&id, &Meta { title, created_ms, lang, ..Default::default() })?;
        Ok(p.to_string_lossy().into())
    }

    pub fn audio_path(&self, id: String) -> R<String> {
        Ok(self.lib.audio(&id)?.to_string_lossy().into())
    }

    pub fn rename(&self, id: String, title: String) -> R<()> {
        let mut m = self.lib.meta(&id)?;
        m.title = title;
        Ok(self.lib.set_meta(&id, &m)?)
    }

    pub fn set_lang(&self, id: String, lang: String) -> R<()> {
        let mut m = self.lib.meta(&id)?;
        m.lang = lang;
        Ok(self.lib.set_meta(&id, &m)?)
    }

    pub fn set_marks(&self, id: String, marks: Vec<u64>) -> R<()> {
        let mut m = self.lib.meta(&id)?;
        m.marks = marks;
        Ok(self.lib.set_meta(&id, &m)?)
    }

    pub fn delete(&self, id: String) -> R<()> {
        Ok(self.lib.delete(&id)?)
    }

    pub fn restore(&self, id: String) -> R<()> {
        Ok(self.lib.restore(&id)?)
    }

    pub fn empty_trash(&self) -> R<()> {
        Ok(self.lib.empty_trash()?)
    }

    pub fn segments(&self, id: String) -> R<Vec<Seg>> {
        Ok(self.lib.transcript(&id)?.segments.into_iter().map(|s| Seg { start_ms: s.start_ms, end_ms: s.end_ms, text: s.text }).collect())
    }

    /// The person corrected a line (empty text removes it).
    pub fn edit_segment(&self, id: String, index: u32, text: String) -> R<()> {
        let mut t = self.lib.transcript(&id)?;
        let i = index as usize;
        if i >= t.segments.len() {
            return Err(GrError::NoSuch);
        }
        let clean = gr_core::transcript::clean(&text);
        if clean.is_empty() {
            t.segments.remove(i);
        } else {
            t.segments[i].text = clean;
        }
        t.edited = true;
        Ok(self.lib.set_transcript(&id, &t)?)
    }

    pub fn edited(&self, id: String) -> R<bool> {
        Ok(self.lib.transcript(&id)?.edited)
    }

    /// Starts the words over (another language or model): the old ones are dropped.
    pub fn clear_text(&self, id: String) -> R<()> {
        Ok(self.lib.set_transcript(&id, &Default::default())?)
    }

    pub fn text(&self, id: String, times: bool) -> R<String> {
        Ok(self.lib.transcript(&id)?.to_text(times))
    }

    pub fn srt(&self, id: String) -> R<String> {
        Ok(self.lib.transcript(&id)?.to_srt())
    }

    pub fn search(&self, query: String) -> R<Vec<Hit>> {
        let mut out = vec![];
        let mut cache: Option<(String, Vec<gr_core::transcript::Segment>)> = None;
        for (id, seg) in self.lib.search(&query)? {
            if seg < 0 {
                let m = self.lib.meta(&id).unwrap_or_default();
                out.push(Hit { id, seg, at_ms: 0, text: m.title });
                continue;
            }
            if cache.as_ref().map(|c| c.0 != id).unwrap_or(true) {
                cache = Some((id.clone(), self.lib.transcript(&id).map(|t| t.segments).unwrap_or_default()));
            }
            if let Some(s) = cache.as_ref().and_then(|c| c.1.get(seg as usize)) {
                out.push(Hit { id: id.clone(), seg, at_ms: s.start_ms, text: s.text.clone() });
            }
        }
        Ok(out)
    }

    /// Loudness bars for the waveform.
    pub fn bars(&self, id: String, n: u32) -> R<Vec<f32>> {
        Ok(gr_core::audio::bars(&self.lib.audio(&id)?, n)?)
    }

    /// Turns a sound file (WAV, MP3, M4A, FLAC, OGG) into a new recording `id`.
    pub fn import_file(&self, id: String, path: String, title: String, from_file: String, created_ms: i64, lang: String, progress: Arc<dyn Progress>) -> R<RecInfo> {
        let out = PathBuf::from(self.lib.create(&id, &Meta { title, created_ms, lang, from_file, ..Default::default() })?);
        let r = gr_core::audio::import(std::path::Path::new(&path), &out, &mut |s| progress.on(s));
        if let Err(e) = r {
            let _ = self.lib.delete(&id);
            let _ = self.lib.empty_trash();
            return Err(e.into());
        }
        self.get(id)
    }

    /// Room the recordings take, in bytes.
    pub fn bytes_used(&self) -> u64 {
        self.lib.bytes_used()
    }
}

/// The open sound file of a recording in progress.
#[derive(uniffi::Object)]
pub struct Recorder {
    w: Mutex<Option<gr_core::audio::WavWriter>>,
}

#[uniffi::export]
impl Recorder {
    #[uniffi::constructor]
    pub fn open(path: String, input_rate: u32) -> R<Arc<Self>> {
        Ok(Arc::new(Self { w: Mutex::new(Some(gr_core::audio::WavWriter::open(std::path::Path::new(&path), input_rate)?)) }))
    }

    pub fn append(&self, samples: Vec<i16>) -> R<u64> {
        let mut g = self.w.lock().unwrap();
        let w = g.as_mut().ok_or(GrError::Stopped)?;
        w.append(&samples)?;
        Ok(w.millis())
    }

    pub fn flush(&self) -> R<()> {
        if let Some(w) = self.w.lock().unwrap().as_mut() {
            w.flush()?;
        }
        Ok(())
    }

    pub fn finish(&self) -> R<u64> {
        let mut g = self.w.lock().unwrap();
        let ms = match g.as_mut() {
            Some(w) => {
                w.flush()?;
                w.millis()
            }
            None => 0,
        };
        *g = None;
        Ok(ms)
    }
}

/// A stop switch for a running transcription step.
#[derive(uniffi::Object, Default)]
pub struct Stopper {
    flag: Arc<AtomicBool>,
}

#[uniffi::export]
impl Stopper {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self::default())
    }

    pub fn stop(&self) {
        self.flag.store(true, Ordering::Relaxed);
    }

    pub fn stopped(&self) -> bool {
        self.flag.load(Ordering::Relaxed)
    }
}

#[derive(uniffi::Object)]
pub struct Transcriber {
    e: gr_core::engine::Engine,
}

#[uniffi::export]
impl Transcriber {
    /// Loads a model the app checked with [`model_ok`] (takes a second or two).
    #[uniffi::constructor]
    pub fn load(path: String, key: String) -> R<Arc<Self>> {
        Ok(Arc::new(Self { e: gr_core::engine::Engine::load(std::path::Path::new(&path), &key)? }))
    }

    pub fn model(&self) -> String {
        self.e.model.clone()
    }

    /// One chunk (about `chunk_ms`) of recording `id`; call again until `finished`.
    pub fn step(&self, recs: Arc<Recordings>, id: String, lang: String, chunk_ms: u64, threads: i32, progress: Arc<dyn Progress>, stop: Arc<Stopper>) -> R<StepInfo> {
        let p = progress.clone();
        let s = self.e.step(&recs.lib, &id, &lang, chunk_ms, threads, Box::new(move |x| {
            let _ = p.on(x);
        }), stop.flag.clone())?;
        Ok(StepInfo { done_ms: s.done_ms, total_ms: s.total_ms, finished: s.finished, lang: s.lang })
    }
}
