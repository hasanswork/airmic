//! AirMic dictation: speech in, text out. No window, no network besides the
//! one model download.

mod cohere;
pub mod engine;
pub mod model;
mod tidy;
#[cfg(windows)]
pub mod win;
