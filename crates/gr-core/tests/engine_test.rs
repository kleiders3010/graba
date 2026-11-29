//! Needs the base model and whisper.cpp's sample (scripts/fetch_test_files.sh):
//! GRABA_MODEL=<ggml-base-q5_1.bin> GRABA_JFK=<jfk.wav>. Without them the tests say so and pass.
use std::sync::atomic::AtomicBool;
use std::sync::Arc;

use gr_core::audio::WavWriter;
use gr_core::engine::Engine;
use gr_core::store::{Library, Meta};

fn files() -> Option<(String, String)> {
    match (std::env::var("GRABA_MODEL"), std::env::var("GRABA_JFK")) {
        (Ok(m), Ok(j)) => Some((m, j)),
        _ => {
            eprintln!("SKIPPED: set GRABA_MODEL and GRABA_JFK");
            None
        }
    }
}

fn jfk(path: &str) -> Vec<i16> {
    let b = std::fs::read(path).unwrap();
    b[44..].chunks_exact(2).map(|c| i16::from_le_bytes([c[0], c[1]])).collect()
}

/// A long recording goes chunk by chunk, keeps going after a stop, skips silence without made-up words, and its
/// words land at the right times.
#[test]
fn chunks_resume_and_times_line_up() {
    let Some((model, j)) = files() else { return };
    let d = std::env::temp_dir().join(format!("graba-engine-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&d);
    let lib = Library::open(&d).unwrap();
    let id = "20261129-0500-jfk1";
    let p = lib.create(id, &Meta { title: "JFK".into(), ..Default::default() }).unwrap();
    let speech = jfk(&j);
    let mut w = WavWriter::open(&p, 16_000).unwrap();
    w.append(&speech).unwrap(); // 0 - 11 s
    w.append(&vec![0i16; 16_000 * 40]).unwrap(); // 40 s of silence
    w.append(&speech).unwrap(); // 51 - 62 s
    drop(w);

    let e = Engine::load(std::path::Path::new(&model), "base").unwrap();
    // a stop before the first step: nothing is saved
    let stop = Arc::new(AtomicBool::new(true));
    assert!(e.step(&lib, id, "en", 20_000, 4, Box::new(|_| {}), stop).is_err());
    assert_eq!(lib.transcript(id).unwrap().done_ms, 0);

    let mut steps = 0;
    loop {
        let s = e.step(&lib, id, "en", 20_000, 4, Box::new(|_| {}), Arc::new(AtomicBool::new(false))).unwrap();
        steps += 1;
        if s.finished {
            break;
        }
        assert!(steps < 10);
    }
    assert!(steps >= 3, "{steps}"); // pinned: 62 s in 20 s chunks
    let t = lib.transcript(id).unwrap();
    let text = t.to_text(false).to_lowercase();
    assert_eq!(text.matches("your country").count(), 4, "{text}"); // pinned: the line is said twice, twice each
    // nothing in the silence
    assert!(t.segments.iter().all(|s| s.end_ms <= 12_500 || s.start_ms >= 50_000), "{:?}", t.segments);
    // the second time starts near 51 s
    let second = t.segments.iter().find(|s| s.start_ms >= 50_000).unwrap();
    assert!((50_000..54_000).contains(&second.start_ms), "{second:?}");
    assert_eq!(t.lang, "en");
}

/// "Find out" detects the language from the speech.
#[test]
fn finds_the_language() {
    let Some((model, j)) = files() else { return };
    let d = std::env::temp_dir().join(format!("graba-lang-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&d);
    let lib = Library::open(&d).unwrap();
    let id = "20261129-0500-jfk2";
    let p = lib.create(id, &Meta::default()).unwrap();
    WavWriter::open(&p, 16_000).unwrap().append(&jfk(&j)).unwrap();
    let e = Engine::load(std::path::Path::new(&model), "base").unwrap();
    let s = e.step(&lib, id, "", 120_000, 4, Box::new(|_| {}), Arc::new(AtomicBool::new(false))).unwrap();
    assert!(s.finished);
    assert_eq!(s.lang, "en");
}
