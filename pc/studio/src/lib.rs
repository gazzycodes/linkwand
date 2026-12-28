//! The webcam studio: finds the person in the phone's picture and puts the look on it.
//!
//! * `frame`: a picture as it comes from the video decoder.
//! * `net`, `person`: tell the person from the room.
//! * `look`: everything that can be set.
//! * `figure`: a drawn person, for when no camera is on.
//! * `gpu`, `passes`, `look.wgsl`: the drawing, on the graphics card.
//! * `studio`: all of it together.
pub mod aim;
pub mod face;
pub mod figure;
pub mod flight;
pub mod frame;
pub mod gpu;
pub mod look;
pub mod net;
pub mod out;
pub mod passes;
pub mod person;
pub mod studio;
