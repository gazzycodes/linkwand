//! What the engine needs from the computer it runs on. Windows is one implementation, the tests bring their own.
use crate::cam::Cam;
use crate::input::Input;
use anyhow::{bail, Result};
use serde_json::{json, Value};
use std::path::{Path, PathBuf};
use std::sync::Arc;

#[derive(Debug, Clone, PartialEq)]
pub enum Clip {
    Text(String),
    Image(Vec<u8>),
    Files(Vec<PathBuf>),
}

/// Things that happen on the computer and matter to the phone.
#[derive(Debug, Clone)]
pub enum Event {
    Clip(Clip),
    /// Which app is in front: `{app, exe, title}`.
    Front(Value),
    /// What is playing and how loud: `{title, artist, playing, vol, mute}`.
    Media(Value),
    /// Send these to the phone.
    Send(Vec<PathBuf>),
    /// The stop shortcut on the PC's own keyboard.
    StopKey,
    /// Back from sleep, or the network changed.
    Woke,
    /// Somebody clicked or answered a notification of the phone's: `{n, do, text, k}`.
    Notice(Value),
    /// The webcam has something to say to the window.
    CamWindow(Value),
    /// The webcam has something to say to the phones, live or not.
    CamPhones(Value),
}

pub trait Desk: Send + Sync + 'static {
    fn name(&self) -> String;
    fn seal(&self, b: &[u8]) -> Result<Vec<u8>> {
        Ok(b.to_vec())
    }

    fn unseal(&self, b: &[u8]) -> Result<Vec<u8>> {
        Ok(b.to_vec())
    }

    fn input(&self, _: &[Input]) {}
    fn set_clip(&self, _: &Clip) -> Result<()> {
        Ok(())
    }

    fn places(&self) -> Vec<Value> {
        vec![]
    }

    fn downloads(&self) -> PathBuf;
    fn trash(&self, _: &Path) -> Result<()> {
        bail!("not here")
    }

    fn open(&self, _: &str) -> Result<()> {
        bail!("not here")
    }

    fn reveal(&self, _: &Path) -> Result<()> {
        bail!("not here")
    }

    /// A picture of a monitor, or of what is at a place on it.
    fn shot(&self, _: &Value) -> Result<(Value, Vec<u8>)> {
        bail!("not here")
    }

    fn icon(&self, _: &Path, _: u32) -> Result<Vec<u8>> {
        bail!("not here")
    }

    /// Shows or hides the markers the phone's camera looks for, and says where they are.
    fn aim(&self, _: bool) -> Result<Value> {
        bail!("not here")
    }

    fn windows(&self) -> Result<Value> {
        Ok(json!([]))
    }

    /// What is at this place: files, a page address, a picture of the window.
    fn grab(&self, _: &Value) -> Result<Value> {
        bail!("not here")
    }

    /// The small things around a place that the aim can hold on to: links and files, each with its box.
    fn near(&self, _: &Value) -> Result<Value> {
        bail!("not here")
    }

    /// The words at this place: what is selected, else what the window says.
    fn read(&self, _: &Value) -> Result<Value> {
        bail!("not here")
    }

    fn folder_at(&self, _: &Value) -> Option<PathBuf> {
        None
    }

    /// lock, sleep, volume and so on.
    fn act(&self, _: &Value) -> Result<Value> {
        bail!("not here")
    }

    /// What takes the phone's camera, if this computer can.
    fn cam(&self) -> Option<Arc<dyn Cam>> {
        None
    }

    /// The phone started or stopped steering.
    fn steering(&self, _: bool) {}
    /// The phone's screen is on with the app in view, so it's worth telling it what happens here.
    fn awake(&self, _: bool) {}
    /// Something arrived.
    fn landed(&self, _: &[PathBuf], _: &Value) {}
    /// Phone came, phone left, someone wants to pair.
    fn note(&self, _: &str, _: &str) {}
    /// Shows one of the phone's notifications for a moment. One with the same number takes its place.
    fn pop(&self, _: &crate::notices::Pop) {}
    /// Takes it away again, or all of them.
    fn unpop(&self, _: Option<u64>) {}
    /// Nobody sits here, or at least nobody who may read anything.
    fn locked(&self) -> bool {
        false
    }

    /// Copies something that belongs in no history.
    fn set_code(&self, t: &str) -> Result<()> {
        self.set_clip(&Clip::Text(t.into()))
    }
}
