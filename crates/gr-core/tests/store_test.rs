use gr_core::audio::{self, WavWriter};
use gr_core::store::{Library, Meta};
use gr_core::transcript::{Segment, Transcript};

fn tmp(name: &str) -> std::path::PathBuf {
    let d = std::env::temp_dir().join(format!("graba-test-{name}-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&d);
    std::fs::create_dir_all(&d).unwrap();
    d
}

fn tone(rate: u32, ms: u64) -> Vec<i16> {
    (0..rate as u64 * ms / 1000).map(|i| ((i as f32 * 440.0 * 6.283 / rate as f32).sin() * 8000.0) as i16).collect()
}

/// A recording cut off mid-way (no stop, no flush) is a whole file up to its last block.
#[test]
fn a_recording_cut_short_is_still_a_valid_file() {
    let d = tmp("cut");
    let p = d.join("a.wav");
    {
        let mut w = WavWriter::open(&p, 16_000).unwrap();
        for _ in 0..3 {
            w.append(&tone(16_000, 1000)).unwrap();
        }
        // dropped without flush: like the app being killed
    }
    assert_eq!(audio::wav_millis(&p).unwrap(), 3000); // pinned: three 1 s blocks
    let s = audio::read_span(&p, 1000, 1000).unwrap();
    assert_eq!(s.len(), 16_000);
    // and more can be added after it (resume)
    let mut w = WavWriter::open(&p, 16_000).unwrap();
    w.append(&tone(16_000, 500)).unwrap();
    assert_eq!(w.millis(), 3500);
}

/// A 48 kHz microphone (desktop) is stored at 16 kHz with the same length.
#[test]
fn other_rates_are_stored_at_16k() {
    let d = tmp("rate");
    let p = d.join("a.wav");
    let mut w = WavWriter::open(&p, 48_000).unwrap();
    for _ in 0..4 {
        w.append(&tone(48_000, 250)).unwrap();
    }
    let ms = audio::wav_millis(&p).unwrap();
    assert!((999..=1001).contains(&ms), "{ms}"); // pinned: 1 s of input
}

/// Undo of a delete puts the recording back with its words; emptying the trash removes it for good.
#[test]
fn delete_has_undo_then_goes_for_good() {
    let d = tmp("del");
    let lib = Library::open(&d).unwrap();
    let a = lib.create("20261129-0400-aaaa", &Meta { title: "Class 1".into(), created_ms: 1, ..Default::default() }).unwrap();
    WavWriter::open(&a, 16_000).unwrap().append(&tone(16_000, 200)).unwrap();
    let mut t = Transcript::default();
    t.add_chunk(vec![Segment { start_ms: 0, end_ms: 100, text: " Hola ".into() }], 200);
    lib.set_transcript("20261129-0400-aaaa", &t).unwrap();
    lib.delete("20261129-0400-aaaa").unwrap();
    assert!(lib.list().unwrap().is_empty());
    lib.restore("20261129-0400-aaaa").unwrap();
    assert_eq!(lib.list().unwrap().len(), 1);
    assert_eq!(lib.transcript("20261129-0400-aaaa").unwrap().segments[0].text, "Hola");
    lib.delete("20261129-0400-aaaa").unwrap();
    lib.empty_trash().unwrap();
    assert!(lib.restore("20261129-0400-aaaa").is_err());
}

/// Ids become folder names: anything that could leave the folder is refused.
#[test]
fn ids_cannot_leave_the_folder() {
    let d = tmp("ids");
    let lib = Library::open(&d).unwrap();
    for bad in ["../../etc", "..", "a/b/c/d/e/f", "C:\\x\\y\\zzzz", "short"] {
        assert!(lib.create(bad, &Meta::default()).is_err(), "{bad}");
    }
}

/// Search finds words without accents or case, in titles and transcripts, newest recording first.
#[test]
fn search_ignores_accents_and_case() {
    let d = tmp("find");
    let lib = Library::open(&d).unwrap();
    for (id, at, title, words) in [("20261129-0400-aaaa", 1, "Reunión", "el presupuesto del año"), ("20261129-0500-bbbb", 2, "Lecture", "the Café budget")] {
        let a = lib.create(id, &Meta { title: title.into(), created_ms: at, ..Default::default() }).unwrap();
        WavWriter::open(&a, 16_000).unwrap().append(&tone(16_000, 100)).unwrap();
        let mut t = Transcript::default();
        t.add_chunk(vec![Segment { start_ms: 0, end_ms: 50, text: words.into() }], 100);
        lib.set_transcript(id, &t).unwrap();
    }
    assert_eq!(lib.search("cafe").unwrap(), vec![("20261129-0500-bbbb".to_string(), 0)]);
    assert_eq!(lib.search("REUNION").unwrap(), vec![("20261129-0400-aaaa".to_string(), -1)]);
    assert_eq!(lib.search("budget").unwrap().len(), 1);
}

/// whisper's markers for silence are not words; SRT and text exports have the right shape.
#[test]
fn markers_dropped_and_exports() {
    let mut t = Transcript::default();
    t.add_chunk(
        vec![
            Segment { start_ms: 0, end_ms: 1500, text: " Good morning.".into() },
            Segment { start_ms: 1500, end_ms: 3000, text: "[BLANK_AUDIO]".into() },
            Segment { start_ms: 1600, end_ms: 2500, text: " Let's start.".into() },
            Segment { start_ms: 6000, end_ms: 7000, text: "(música)".into() },
            Segment { start_ms: 6000, end_ms: 7250, text: "Next point".into() },
        ],
        8000,
    );
    assert_eq!(t.segments.len(), 3);
    assert_eq!(t.to_text(false), "Good morning. Let's start.\n\nNext point\n");
    assert_eq!(t.to_text(true), "[0:00] Good morning. Let's start.\n\n[0:06] Next point\n");
    assert!(t.to_srt().starts_with("1\n00:00:00,000 --> 00:00:01,500\nGood morning.\n\n2\n"));
}
