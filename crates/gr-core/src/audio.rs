//! Sound on disk: recordings are 16 kHz mono 16-bit WAV (what whisper reads; 1.9 MB a minute). The writer keeps the
//! header right after every block, so a recording cut short (the phone died, the app was killed) is still a valid
//! file up to its last block. Reading accepts any WAV size fields: a header that lies is fixed from the file length.
use std::fs::{File, OpenOptions};
use std::io::{Read, Seek, SeekFrom, Write};
use std::path::Path;

use crate::Error;

pub const RATE: u32 = 16_000;
const HEADER: u64 = 44;

fn header(data_bytes: u32) -> [u8; 44] {
    let mut h = [0u8; 44];
    h[0..4].copy_from_slice(b"RIFF");
    h[4..8].copy_from_slice(&(36 + data_bytes).to_le_bytes());
    h[8..12].copy_from_slice(b"WAVE");
    h[12..16].copy_from_slice(b"fmt ");
    h[16..20].copy_from_slice(&16u32.to_le_bytes());
    h[20..22].copy_from_slice(&1u16.to_le_bytes()); // PCM
    h[22..24].copy_from_slice(&1u16.to_le_bytes()); // mono
    h[24..28].copy_from_slice(&RATE.to_le_bytes());
    h[28..32].copy_from_slice(&(RATE * 2).to_le_bytes());
    h[32..34].copy_from_slice(&2u16.to_le_bytes());
    h[34..36].copy_from_slice(&16u16.to_le_bytes());
    h[36..40].copy_from_slice(b"data");
    h[40..44].copy_from_slice(&data_bytes.to_le_bytes());
    h
}

/// Appends sound to a recording. Input at any rate (the microphone's own) is turned into 16 kHz on the way in.
pub struct WavWriter {
    f: File,
    data: u64,
    rs: Resampler,
}

impl WavWriter {
    /// A new file, or more sound after what an existing recording holds (resume after a pause in another session).
    pub fn open(path: &Path, input_rate: u32) -> Result<Self, Error> {
        let mut f = OpenOptions::new().read(true).write(true).create(true).truncate(false).open(path)?;
        let len = f.metadata()?.len();
        let data = if len >= HEADER { (len - HEADER) & !1 } else { 0 };
        f.seek(SeekFrom::Start(0))?;
        f.write_all(&header(data as u32))?;
        f.set_len(HEADER + data)?;
        f.seek(SeekFrom::End(0))?;
        Ok(Self { f, data, rs: Resampler::new(input_rate.max(1), RATE) })
    }

    /// Adds one block (mono samples at the input rate) and makes the header match: the file is whole after each call.
    pub fn append(&mut self, samples: &[i16]) -> Result<(), Error> {
        let out = self.rs.push(samples);
        if out.is_empty() {
            return Ok(());
        }
        if self.data + out.len() as u64 * 2 > u32::MAX as u64 - 64 {
            return Err(Error::TooLong);
        }
        let mut b = Vec::with_capacity(out.len() * 2);
        for s in &out {
            b.extend_from_slice(&s.to_le_bytes());
        }
        self.f.write_all(&b)?;
        self.data += b.len() as u64;
        self.f.seek(SeekFrom::Start(0))?;
        self.f.write_all(&header(self.data as u32))?;
        self.f.seek(SeekFrom::End(0))?;
        Ok(())
    }

    /// Writes what the disk may still hold in memory; called at pause and stop.
    pub fn flush(&mut self) -> Result<(), Error> {
        self.f.sync_data()?;
        Ok(())
    }

    pub fn millis(&self) -> u64 {
        self.data / 2 * 1000 / RATE as u64
    }
}

/// Linear resampling, carried across blocks (good enough for speech going into whisper, which works at 16 kHz).
pub struct Resampler {
    step: f64,
    pos: f64,
    last: f32,
    same: bool,
}

impl Resampler {
    pub fn new(from: u32, to: u32) -> Self {
        Self { step: from as f64 / to as f64, pos: 0.0, last: 0.0, same: from == to }
    }

    pub fn push(&mut self, input: &[i16]) -> Vec<i16> {
        if self.same {
            return input.to_vec();
        }
        let mut out = Vec::with_capacity((input.len() as f64 / self.step) as usize + 2);
        // pos runs over [-1, input.len()): -1 is the last sample of the previous block
        let at = |i: isize, last: f32| if i < 0 { last } else { input[i as usize] as f32 };
        while self.pos < input.len() as f64 - 1.0 + 1e-9 && !input.is_empty() {
            let i = self.pos.floor() as isize;
            let t = (self.pos - i as f64) as f32;
            let a = at(i, self.last);
            let b = at(i + 1, self.last);
            out.push((a + (b - a) * t).round().clamp(-32768.0, 32767.0) as i16);
            self.pos += self.step;
        }
        if let Some(&l) = input.last() {
            self.last = l as f32;
            self.pos -= input.len() as f64;
        }
        out
    }
}

/// Length of a recording in milliseconds, from its size on disk.
pub fn wav_millis(path: &Path) -> Result<u64, Error> {
    let len = std::fs::metadata(path)?.len();
    Ok(len.saturating_sub(HEADER) / 2 * 1000 / RATE as u64)
}

/// Samples from `from_ms` for `len_ms` (or to the end), as whisper wants them: f32 in [-1, 1].
pub fn read_span(path: &Path, from_ms: u64, len_ms: u64) -> Result<Vec<f32>, Error> {
    let mut f = File::open(path)?;
    let mut h = [0u8; 44];
    f.read_exact(&mut h).map_err(|_| Error::NotAudio)?;
    if &h[0..4] != b"RIFF" || &h[8..12] != b"WAVE" || u16::from_le_bytes([h[22], h[23]]) != 1 || u32::from_le_bytes([h[24], h[25], h[26], h[27]]) != RATE {
        return Err(Error::NotAudio);
    }
    let start = HEADER + from_ms * RATE as u64 / 1000 * 2;
    f.seek(SeekFrom::Start(start))?;
    let want = (len_ms.min(u64::MAX / RATE as u64) * RATE as u64 / 1000 * 2) as usize;
    let mut b = Vec::new();
    f.take(want as u64).read_to_end(&mut b)?;
    Ok(b.chunks_exact(2).map(|c| i16::from_le_bytes([c[0], c[1]]) as f32 / 32768.0).collect())
}

/// Loudness per slice (0..1, peak) for the waveform picture: `n` bars over the whole recording.
pub fn bars(path: &Path, n: u32) -> Result<Vec<f32>, Error> {
    let total = wav_millis(path)?;
    let n = n.clamp(1, 4000) as u64;
    let mut out = Vec::with_capacity(n as usize);
    let mut f = File::open(path)?;
    let samples = total * RATE as u64 / 1000;
    let per = (samples / n).max(1);
    // read at most 64 samples per bar (spread out), so a 3-hour recording draws quickly
    let stride = (per / 64).max(1);
    for k in 0..n {
        let mut peak = 0f32;
        let mut s = k * per;
        while s < ((k + 1) * per).min(samples) {
            f.seek(SeekFrom::Start(HEADER + s * 2))?;
            let mut two = [0u8; 2];
            if f.read_exact(&mut two).is_err() {
                break;
            }
            peak = peak.max((i16::from_le_bytes(two) as f32 / 32768.0).abs());
            s += stride;
        }
        out.push(peak.min(1.0));
    }
    Ok(out)
}

/// The quietest point (ms) in `[from_ms, to_ms)`, by 50 ms windows: where a transcription chunk may end without
/// cutting a word.
pub fn quietest(path: &Path, from_ms: u64, to_ms: u64) -> Result<u64, Error> {
    let s = read_span(path, from_ms, to_ms.saturating_sub(from_ms))?;
    let w = (RATE / 20) as usize;
    let mut best = (f32::MAX, to_ms);
    for (i, c) in s.chunks(w).enumerate() {
        if c.len() < w {
            break;
        }
        let e: f32 = c.iter().map(|x| x * x).sum();
        if e < best.0 {
            best = (e, from_ms + i as u64 * 50 + 25);
        }
    }
    Ok(best.1)
}

/// Turns an audio file someone picked (WAV, MP3, M4A/AAC, FLAC, OGG Vorbis) into a 16 kHz recording at `out`.
/// `progress` gets the share done (0..1) and returns false to stop.
pub fn import(input: &Path, out: &Path, progress: &mut dyn FnMut(f32) -> bool) -> Result<u64, Error> {
    use symphonia::core::audio::SampleBuffer;
    use symphonia::core::codecs::DecoderOptions;
    use symphonia::core::formats::FormatOptions;
    use symphonia::core::io::MediaSourceStream;
    use symphonia::core::meta::MetadataOptions;
    use symphonia::core::probe::Hint;

    let src = File::open(input)?;
    let mss = MediaSourceStream::new(Box::new(src), Default::default());
    let mut hint = Hint::new();
    if let Some(e) = input.extension().and_then(|e| e.to_str()) {
        hint.with_extension(e);
    }
    let probed = symphonia::default::get_probe()
        .format(&hint, mss, &FormatOptions::default(), &MetadataOptions::default())
        .map_err(|_| Error::NotAudio)?;
    let mut format = probed.format;
    let track = format.default_track().ok_or(Error::NotAudio)?;
    let id = track.id;
    let rate = track.codec_params.sample_rate.ok_or(Error::NotAudio)?;
    let frames = track.codec_params.n_frames;
    let mut dec = symphonia::default::get_codecs().make(&track.codec_params, &DecoderOptions::default()).map_err(|_| Error::NotAudio)?;
    let _ = std::fs::remove_file(out);
    let mut w = WavWriter::open(out, rate)?;
    let mut done_frames = 0u64;
    let mut buf: Option<SampleBuffer<f32>> = None;
    let mut mono = Vec::new();
    let mut since = 0u64;
    loop {
        let packet = match format.next_packet() {
            Ok(p) => p,
            Err(symphonia::core::errors::Error::IoError(_)) => break, // end of the file
            Err(symphonia::core::errors::Error::ResetRequired) => break,
            Err(_) => return Err(Error::NotAudio),
        };
        if packet.track_id() != id {
            continue;
        }
        let decoded = match dec.decode(&packet) {
            Ok(d) => d,
            Err(symphonia::core::errors::Error::DecodeError(_)) => continue, // one bad packet: skip it
            Err(_) => return Err(Error::NotAudio),
        };
        let spec = *decoded.spec();
        let ch = spec.channels.count().max(1);
        let sb = buf.get_or_insert_with(|| SampleBuffer::new(decoded.capacity() as u64, spec));
        if sb.capacity() < decoded.capacity() * ch {
            *sb = SampleBuffer::new(decoded.capacity() as u64, spec);
        }
        sb.copy_interleaved_ref(decoded);
        mono.clear();
        for fr in sb.samples().chunks(ch) {
            let v = fr.iter().sum::<f32>() / ch as f32;
            mono.push((v * 32767.0).round().clamp(-32768.0, 32767.0) as i16);
        }
        done_frames += mono.len() as u64;
        w.append(&mono)?;
        since += mono.len() as u64;
        if since > rate as u64 * 5 {
            since = 0;
            let share = match frames {
                Some(n) if n > 0 => done_frames as f32 / n as f32,
                _ => 0.0, // no frame count in the file: the bar waits rather than guess
            };
            if !progress(share.clamp(0.0, 1.0)) {
                drop(w);
                let _ = std::fs::remove_file(out);
                return Err(Error::Stopped);
            }
        }
    }
    w.flush()?;
    if w.millis() == 0 {
        drop(w);
        let _ = std::fs::remove_file(out);
        return Err(Error::NotAudio);
    }
    Ok(w.millis())
}
