//! What the room needs from the computer it runs on.
use anyhow::Result;
use sidekick_studio::frame::{Colours, Frame};
use sidekick_studio::out::Out;
use std::time::Duration;

/// Reads the phone's compressed pictures.
pub trait Eyes {
    /// Reads one. False when it needs more before it can show anything.
    fn read(&mut self, coded: &[u8], into: &mut Picture) -> Result<bool>;
}

/// A picture as it came out of the decoder: brightness, then colour.
#[derive(Default)]
pub struct Picture {
    pub width: usize,
    pub height: usize,
    pub stride: usize,
    pub light: Vec<u8>,
    pub tint: Vec<u8>,
    pub colours: Colours,
}

impl Picture {
    pub fn frame(&self, turn: u8) -> Frame<'_> {
        Frame {
            width: self.width,
            height: self.height,
            stride: self.stride,
            light: &self.light,
            tint: &self.tint,
            turn,
            colours: self.colours,
        }
    }

    /// Whether something covers the lens: nearly black, and the same everywhere.
    pub fn is_dark(&self) -> bool {
        let black = if self.colours.full { 0 } else { 16 };
        let (mut sum, mut most, mut count) = (0u32, 0u32, 0u32);
        for y in (0..self.height).step_by(self.height / 24 + 1) {
            for x in (0..self.width).step_by(self.width / 32 + 1) {
                let v = (self.light[y * self.stride + x] as u32).saturating_sub(black);
                sum += v;
                most = most.max(v);
                count += 1;
            }
        }
        count > 0 && sum / count < 14 && most < 48
    }
}

/// A program that looks at the camera right now.
#[derive(Clone, Debug, PartialEq)]
pub struct Watcher {
    pub name: String,
    pub size: (u32, u32),
}

/// Where the finished picture goes.
pub trait Show: Send + Sync + 'static {
    fn show(&self, picture: &Out);
    fn watchers(&self) -> Vec<Watcher>;
    /// Sleeps until a program starts or stops looking, at most this long.
    fn wait(&self, most: Duration);
    /// How other programs get to see the camera, and what can still be done about it.
    fn state(&self) -> serde_json::Value {
        serde_json::Value::Null
    }
    /// Something the window wants done about that.
    fn ask(&self, _: &serde_json::Value) -> Result<serde_json::Value> {
        anyhow::bail!("not here")
    }
}
