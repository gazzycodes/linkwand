//! Everything the PC side does that isn't Windows itself. Runs and is tested on any system.

/// What the window may load: its own files and pictures, and nothing from anywhere else. Tests use the same rule.
pub const WINDOW_MAY: &str =
    "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; connect-src 'self'; frame-src 'none'";

pub mod card;
pub mod cam;
pub mod config;
pub mod desk;
pub mod engine;
pub mod files;
pub mod find;
pub mod frame;
pub mod id;
pub mod input;
#[cfg(feature = "lab")]
pub mod lab;
pub mod pair;
pub mod tls;
pub mod marks;
pub mod notices;
