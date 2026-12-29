//! The webcam that other Windows programs see.
//!
//! Other programs load this small library, and it shows them whatever LinkWand last drew. It has two faces, because
//! Windows has two ways to reach a camera:
//!
//! * `show`: DirectShow, which works on Windows 10 and 11 and needs no administrator.
//! * `source`: Media Foundation, the camera system of Windows 11. Windows itself loads this one, as a service.
//!
//! Pictures arrive through shared memory (`share`). When LinkWand isn't running, `idle` draws a quiet card instead.

pub mod idle;
pub mod picture;

#[cfg(windows)]
mod com;
#[cfg(windows)]
pub mod setup;
#[cfg(windows)]
pub mod share;
#[cfg(windows)]
pub mod show;
#[cfg(windows)]
mod source;
#[cfg(windows)]
mod watch;

/// The name people pick in their video app.
pub const NAME: &str = "LinkWand Webcam";
/// What it was called before. Windows 11 would go on listing that one too.
pub const BEFORE: &str = "Sidekick Webcam";

/// Which picture sizes other programs may ask for, best first. All of them have the shape 16:9 or 4:3.
pub const SIZES: [(u32, u32); 5] = [(1920, 1080), (1280, 720), (960, 540), (640, 360), (640, 480)];

#[cfg(windows)]
pub mod ids {
    use windows_core::GUID;
    /// The DirectShow camera.
    pub const SHOW: GUID = GUID::from_u128(0x5d1c0a6e_7f0b_4b52_9c0e_51de_c1c4_0001);
    /// The Media Foundation camera.
    pub const SOURCE: GUID = GUID::from_u128(0x5d1c0a6e_7f0b_4b52_9c0e_51de_c1c4_0002);
}
