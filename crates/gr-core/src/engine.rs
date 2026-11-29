//! Speech to text with whisper.cpp, one chunk at a time: each call reads the next few minutes of a recording,
//! adds their words to its transcript and saves it, so a transcription can stop (the app closed, the phone got hot)
//! and go on later from where it was.
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

use whisper_rs::{FullParams, SamplingStrategy, WhisperContext, WhisperContextParameters};

use crate::store::Library;
use crate::transcript::Segment;
use crate::{audio, Error};

pub struct Engine {
    ctx: WhisperContext,
    pub model: String,
}

/// What one step did.
#[derive(Debug, Clone, PartialEq)]
pub struct Step {
    pub done_ms: u64,
    pub total_ms: u64,
    pub finished: bool,
    pub lang: String,
}

/// Languages offered by name in the app (whisper knows more; "" = find it out from the first minutes).
pub const LANGS: &[&str] = &["", "en", "es", "pt", "fr", "de", "it", "ca"];

impl Engine {
    pub fn load(model_path: &std::path::Path, model: &str) -> Result<Self, Error> {
        let p = model_path.to_str().ok_or_else(|| Error::NoModel("path".into()))?;
        whisper_rs::install_logging_hooks();
        let ctx = WhisperContext::new_with_params(p, WhisperContextParameters::default()).map_err(|e| Error::NoModel(e.to_string()))?;
        Ok(Self { ctx, model: model.to_string() })
    }

    /// Transcribes the next chunk (about `chunk_ms`, ended at the quietest moment of its last 5 s) of recording `id`.
    /// `progress` gets the share of the whole recording done (0..1); `stop` ends the step early (nothing saved for
    /// the cut chunk). `lang` "" = what the transcript already has, else found out now.
    pub fn step(&self, lib: &Library, id: &str, lang: &str, chunk_ms: u64, threads: i32, progress: Box<dyn FnMut(f32) + Send>, stop: Arc<AtomicBool>) -> Result<Step, Error> {
        let wav = lib.audio(id)?;
        let total = audio::wav_millis(&wav)?;
        let mut t = lib.transcript(id)?;
        let from = t.done_ms.min(total);
        if total.saturating_sub(from) < 300 {
            t.done_ms = total;
            if t.model.is_empty() {
                t.model = self.model.clone();
            }
            lib.set_transcript(id, &t)?;
            return Ok(Step { done_ms: total, total_ms: total, finished: true, lang: t.lang });
        }
        let mut end = (from + chunk_ms.max(10_000)).min(total);
        if end < total && end > from + 10_000 {
            end = audio::quietest(&wav, end - 5000, end)?;
        }
        let mut pcm = audio::read_span(&wav, from, end - from)?;
        // whisper dates speech that follows a long silence seconds too early (51 s came out as 45 s): the chunk
        // starts at its first sound, 300 ms before it
        let lead = lead_silence_ms(&pcm).saturating_sub(300);
        let start = from + lead;
        pcm.drain(..((lead * audio::RATE as u64 / 1000) as usize).min(pcm.len()));
        let lang_now = if !lang.is_empty() { lang.to_string() } else { t.lang.clone() };

        // a chunk of silence (a pause in a long lecture) gives no words, only whisper's made-up "Thank you."
        let rms = (pcm.iter().map(|x| x * x).sum::<f32>() / pcm.len().max(1) as f32).sqrt();
        let mut segs = vec![];
        let mut heard = lang_now.clone();
        if rms > 0.002 {
            let mut st = self.ctx.create_state().map_err(|e| Error::Engine(e.to_string()))?;
            let mut p = FullParams::new(SamplingStrategy::Greedy { best_of: 1 });
            p.set_n_threads(threads.clamp(1, 16));
            p.set_language(Some(if lang_now.is_empty() { "auto" } else { lang_now.as_str() }));
            p.set_print_progress(false);
            p.set_print_realtime(false);
            p.set_print_special(false);
            p.set_print_timestamps(false);
            p.set_suppress_blank(true);
            p.set_suppress_nst(true);
            // the end of what came before, so names and spelling carry over between chunks
            let prompt: String = t.segments.iter().rev().take(3).map(|s| s.text.as_str()).collect::<Vec<_>>().into_iter().rev().collect::<Vec<_>>().join(" ");
            let prompt: String = prompt.chars().rev().take(200).collect::<Vec<_>>().into_iter().rev().collect();
            if !prompt.is_empty() {
                p.set_initial_prompt(&prompt);
            }
            let span = (end - from) as f32;
            let (base, all) = (from as f32, total.max(1) as f32);
            let mut cb = progress;
            p.set_progress_callback_safe(move |pc: i32| cb(((base + span * pc.clamp(0, 100) as f32 / 100.0) / all).min(1.0)));
            // whisper-rs 0.16.0's set_abort_callback_safe hands whisper.cpp a pointer of the wrong type (its trampoline
            // is for the closure, the pointer is to a boxed trait object): it read garbage and aborted every encode
            // (error -6). The plain hook with our own function reads the stop flag directly; `stop` outlives full().
            unsafe extern "C" fn should_stop(user: *mut std::ffi::c_void) -> bool {
                unsafe { (*(user as *const AtomicBool)).load(Ordering::Relaxed) }
            }
            unsafe {
                p.set_abort_callback(Some(should_stop));
                p.set_abort_callback_user_data(Arc::as_ptr(&stop) as *mut std::ffi::c_void);
            }
            st.full(p, &pcm).map_err(|e| Error::Engine(e.to_string()))?;
            if stop.load(Ordering::Relaxed) {
                return Err(Error::Stopped);
            }
            if lang_now.is_empty() {
                let id = st.full_lang_id_from_state();
                heard = whisper_rs::get_lang_str(id).unwrap_or("").to_string();
            }
            for seg in st.as_iter() {
                // whisper's times are in 10 ms steps from the chunk's start
                let s = start + seg.start_timestamp().max(0) as u64 * 10;
                let e = start + seg.end_timestamp().max(0) as u64 * 10;
                let text = seg.to_str_lossy().map(|c| c.to_string()).unwrap_or_default();
                segs.push(Segment { start_ms: s.min(end), end_ms: e.min(end), text });
            }
        }
        if stop.load(Ordering::Relaxed) {
            return Err(Error::Stopped);
        }
        if t.lang.is_empty() && !heard.is_empty() {
            t.lang = heard;
        }
        t.model = self.model.clone();
        t.add_chunk(segs, end);
        lib.set_transcript(id, &t)?;
        Ok(Step { done_ms: t.done_ms, total_ms: total, finished: t.done_ms >= total, lang: t.lang })
    }
}

/// How long a chunk is silent before its first sound (50 ms windows, a level well under quiet speech).
fn lead_silence_ms(pcm: &[f32]) -> u64 {
    let w = (audio::RATE / 20) as usize;
    for (i, c) in pcm.chunks(w).enumerate() {
        let rms = (c.iter().map(|x| x * x).sum::<f32>() / c.len().max(1) as f32).sqrt();
        if rms > 0.004 {
            return i as u64 * 50;
        }
    }
    (pcm.len() / w) as u64 * 50
}
