//! The webcam on the PC's side, without anything that is Windows itself.
//!
//! * `ends`: what this needs from the computer: a video decoder, and somewhere to show the finished picture.
//! * `book`: what is remembered, in a file of its own.
//! * `scene`: which scene is on: face, desk or away.
//! * `room`: where it all comes together, on threads that sleep while nobody looks.
//! * `chooser`: how many of the small looks fit between two pictures.
//! * `sps`: what a video stream says about its own size and colours.
//! * `ask`: what the window can ask for.
//! * `zoom`: who zooms, the phone's lens or the framing here.
//! * `about`: what the phone says about its camera, checked.
mod about;
mod ask;
mod book;
mod chooser;
mod ends;
#[cfg(feature = "lab")]
pub mod lab;
pub mod mic;
mod room;
mod scene;
mod sound;
pub mod sps;
mod zoom;

pub use ends::{Eyes, Mute, Picture, Player, Show, Speakers, Watcher};
pub use mic::{Outlet, Stream};
pub use room::{Parts, Room};
pub use linkwand_studio::out::Out;
