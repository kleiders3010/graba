//! A recording's words: segments with their times, how far the transcription got, and the ways out (text, subtitles).
use serde::{Deserialize, Serialize};

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Segment {
    pub start_ms: u64,
    pub end_ms: u64,
    pub text: String,
}

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct Transcript {
    /// Language whisper heard ("en", "es"), or what the person chose.
    #[serde(default)]
    pub lang: String,
    /// Model file it was made with ("base", "small").
    #[serde(default)]
    pub model: String,
    /// Audio up to here is done; the next chunk starts here.
    #[serde(default)]
    pub done_ms: u64,
    #[serde(default)]
    pub segments: Vec<Segment>,
    /// The person changed the words by hand (a new transcription asks before replacing them).
    #[serde(default)]
    pub edited: bool,
}

/// Cleans what whisper wrote: control characters out, runs of spaces folded, its non-speech markers dropped.
pub fn clean(s: &str) -> String {
    let t: String = s.chars().filter(|c| !c.is_control() && !matches!(*c, '\u{200b}'..='\u{200f}' | '\u{202a}'..='\u{202e}' | '\u{2066}'..='\u{2069}' | '\u{feff}')).collect();
    let t = t.split_whitespace().collect::<Vec<_>>().join(" ");
    let low = t.to_lowercase();
    // whisper's own markers for silence or noise, in brackets: [BLANK_AUDIO], (music), [Música]
    let marker = (t.starts_with('[') && t.ends_with(']')) || (t.starts_with('(') && t.ends_with(')')) || (t.starts_with('*') && t.ends_with('*'));
    if marker || low == "..." {
        return String::new();
    }
    t
}

pub fn clock(ms: u64, long: bool) -> String {
    let s = ms / 1000;
    if long || s >= 3600 { format!("{}:{:02}:{:02}", s / 3600, s / 60 % 60, s % 60) } else { format!("{}:{:02}", s / 60, s % 60) }
}

fn srt_time(ms: u64) -> String {
    format!("{:02}:{:02}:{:02},{:03}", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
}

impl Transcript {
    /// Plain text: one paragraph per pause of 2 s or more, with the time in front when `times`.
    pub fn to_text(&self, times: bool) -> String {
        let mut out = String::new();
        let long = self.segments.last().map(|s| s.end_ms >= 3_600_000).unwrap_or(false);
        let mut prev_end: Option<u64> = None;
        for s in &self.segments {
            let new_par = prev_end.map(|e| s.start_ms >= e + 2000).unwrap_or(true);
            if new_par {
                if !out.is_empty() {
                    out.push_str("\n\n");
                }
                if times {
                    out.push('[');
                    out.push_str(&clock(s.start_ms, long));
                    out.push_str("] ");
                }
            } else {
                out.push(' ');
            }
            out.push_str(&s.text);
            prev_end = Some(s.end_ms);
        }
        if !out.is_empty() {
            out.push('\n');
        }
        out
    }

    /// Subtitles (SRT), for a video of the same talk.
    pub fn to_srt(&self) -> String {
        let mut out = String::new();
        for (i, s) in self.segments.iter().enumerate() {
            out.push_str(&format!("{}\n{} --> {}\n{}\n\n", i + 1, srt_time(s.start_ms), srt_time(s.end_ms.max(s.start_ms + 1)), s.text));
        }
        out
    }

    /// Where `query` appears (segment indexes), ignoring case and accents ("cafe" finds "café").
    pub fn find(&self, query: &str) -> Vec<u32> {
        let q = fold(query);
        if q.is_empty() {
            return vec![];
        }
        self.segments.iter().enumerate().filter(|(_, s)| fold(&s.text).contains(&q)).map(|(i, _)| i as u32).collect()
    }

    /// Adds a chunk's segments (already moved to the recording's times) and moves `done_ms` on.
    pub fn add_chunk(&mut self, segs: Vec<Segment>, done_ms: u64) {
        for s in segs {
            let text = clean(&s.text);
            if text.is_empty() {
                continue;
            }
            self.segments.push(Segment { start_ms: s.start_ms, end_ms: s.end_ms.max(s.start_ms), text });
        }
        self.done_ms = self.done_ms.max(done_ms);
    }
}

/// Lower case without accents, for search.
pub fn fold(s: &str) -> String {
    s.to_lowercase()
        .chars()
        .map(|c| match c {
            'á' | 'à' | 'ä' | 'â' | 'ã' => 'a',
            'é' | 'è' | 'ë' | 'ê' => 'e',
            'í' | 'ì' | 'ï' | 'î' => 'i',
            'ó' | 'ò' | 'ö' | 'ô' | 'õ' => 'o',
            'ú' | 'ù' | 'ü' | 'û' => 'u',
            'ñ' => 'n',
            'ç' => 'c',
            c => c,
        })
        .collect::<String>()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}
