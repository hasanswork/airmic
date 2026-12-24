//! AirMic dictation: speech in, text out. No window, no network besides the
//! one model download.

pub mod engine;
pub mod model;
#[cfg(windows)]
pub mod win;
