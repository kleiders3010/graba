//! Graba's core: recordings on disk, importing audio files, and turning speech into text on this device with
//! whisper.cpp. Nothing here uses the network; the model file is downloaded by the app and checked with [`model`].
pub mod audio;
pub mod engine;
pub mod model;
pub mod store;
pub mod transcript;

#[derive(Debug)]
pub enum Error {
    Io(std::io::Error),
    /// Not a sound file we can read.
    NotAudio,
    /// A recording or file that isn't there (or an id that can't be one).
    NoSuch,
    Exists,
    /// A saved file that can't be read back.
    Damaged,
    /// Over the WAV size limit (about 37 hours at 16 kHz).
    TooLong,
    /// The person stopped it.
    Stopped,
    /// The speech model is missing or not the file we expect.
    NoModel(String),
    /// whisper.cpp itself failed.
    Engine(String),
}

impl From<std::io::Error> for Error {
    fn from(e: std::io::Error) -> Self {
        Error::Io(e)
    }
}

impl std::fmt::Display for Error {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{self:?}")
    }
}

impl std::error::Error for Error {}
