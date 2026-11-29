# Graba

Record a class, a meeting or a voice note, and get the words written down **on your own device**. No account, no
time limits, nothing uploaded. Android and Windows.

- **Record** with the screen locked or other apps open; pause, go on, mark moments and stop from the notification.
- **Transcribe**: speech becomes text on the device with [whisper.cpp](https://github.com/ggml-org/whisper.cpp)
  (MIT). The speech model is downloaded once (60 MB, or 190 MB for the more exact one) from this repository's
  [models-1 release](https://github.com/kleiders3010/graba/releases/tag/models-1) (whisper.cpp's files, unchanged) and
  checked by its SHA-256; a cut download goes on from where it stopped; after that no internet is needed. Long
  recordings are done a few minutes at a time and go on later from where they stopped, also after a restart.
- **Open audio files**: WAV, MP3, M4A, FLAC, OGG; on Android also WhatsApp voice notes (Opus), AMR and the sound
  of videos, from the file picker or "Share" in another app.
- **Read, search and correct**: tap a line to hear it, the text follows the sound (0.75× to 2×, also on Windows),
  jump to marks, search every recording at once (accents and capitals don't matter), correct a line by hand.
- **Take it out**: share the text into a chat, save it (.txt with times) or as subtitles (.srt), send the sound as
  .m4a (Android) or save it as .wav; save every recording in one .zip and bring them back on another device.
- English and Spanish; light and dark.

## Privacy

Recordings and their words stay on the device, in the app's own folder; they are not in backups or phone-to-phone
transfers. The app contacts the internet only to download the speech model (github.com, this repository) and, if you send it,
feedback (feedback.jurisgames.com). Full text: https://apps.jurisgames.com/privacy/#graba

## Problems or ideas

In the app: ⋮ › Send feedback. If the app doesn't open at all, open an issue at
https://github.com/kleiders3010/graba/issues or email hello@jurisgames.com.

## Building

- Core and bridge (Rust): `scripts/patch-whisper-sys.sh` once, then `scripts\with-msvc.bat cargo test -p gr-core`
  (engine tests need `GRABA_MODEL=<ggml-base-q5_1.bin>` and `GRABA_JFK=<whisper.cpp's samples/jfk.wav>`).
- Android libraries: `scripts/build-android-libs.sh` (NDK 29, VS 18 cmake + Ninja), then `app/gradlew -p app :android:assembleRelease`.
- Desktop: `app/gradlew -p app :desktop:test` (uses `target/debug/gr_ffi.dll`).

## License

Apache-2.0. whisper.cpp is MIT; whisper-rs and whisper-rs-sys are Unlicense; the speech models are OpenAI Whisper's
(MIT), as converted by whisper.cpp.
