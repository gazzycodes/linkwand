//! The microphone's side of the room: where the phone's sound goes, and whether it goes anywhere at all.
//!
//! Asking Windows for its outputs and opening one can take a while, so that is done by `Room` with nothing locked.
use crate::ends::Player;
use crate::mic::{best, Outlet, Stream};
use anyhow::Result;
use serde_json::{json, Value};
use std::sync::{Arc, Mutex};

#[derive(Default)]
pub struct Sound {
    pub stream: Arc<Mutex<Stream>>,
    /// What plays it. Dropping it ends that.
    playing: Option<Box<dyn Player>>,
    pub outlets: Vec<Outlet>,
    /// The run of the webcam that they were last looked up for.
    pub looked_for: u64,
    /// The phone's microphone is on, and there is somewhere to play it.
    pub on: bool,
    problem: Option<String>,
    /// When the newest sound was taken, by the phone's clock.
    newest: u32,
}

impl Sound {
    pub fn off(&mut self) {
        self.silence();
        self.on = false;
        self.problem = None
    }

    /// Ends what plays now, because it goes on somewhere else.
    pub fn silence(&mut self) {
        self.stream.lock().unwrap().stop();
        self.playing = None
    }

    /// How starting it went. None when there is nothing it could be played into.
    pub fn started(&mut self, how: Option<Result<Box<dyn Player>>>) {
        self.on = false;
        match how {
            Some(Ok(player)) => {
                self.playing = Some(player);
                self.problem = None;
                self.on = true
            }
            Some(Err(e)) => self.problem = Some(format!("{e:#}")),
            None => self.problem = Some("This PC has no virtual cable yet".into()),
        }
    }

    /// A piece of sound from the phone. False when there is nowhere to play it any more.
    pub fn hear(&mut self, taken: u32, samples: &[u8], now: f64) -> bool {
        if !self.on {
            return true;
        }
        let Some(player) = &self.playing else { return true };
        if !player.is_alive() {
            self.off();
            self.problem = Some("The output for the phone's sound is gone".into());
            return false;
        }
        self.newest = taken;
        self.stream.lock().unwrap().push(samples, taken as f64, now);
        true
    }

    /// A picture is out. The sound waits for it. `taken` is the lower half of the phone's clock.
    pub fn shown(&mut self, taken: u16, now: f64) {
        if self.on && taken != 0 && self.newest != 0 {
            let apart = taken.wrapping_sub(self.newest as u16) as i16;
            self.stream.lock().unwrap().picture(self.newest as f64 + apart as f64, now)
        }
    }

    pub fn level(&self) -> f32 {
        if self.on {
            self.stream.lock().unwrap().level()
        } else {
            0.0
        }
    }

    /// What the phone has to know: whether it may send sound, and what the call has to use.
    pub fn for_phone(&self, chosen: &str) -> Value {
        let to = best(&self.outlets, chosen);
        json!({"on": self.on, "to": to.map(|o| o.microphone()), "why": self.problem})
    }

    pub fn state(&self, chosen: &str) -> Value {
        let to = best(&self.outlets, chosen);
        let stream = self.stream.lock().unwrap();
        json!({
            "on": self.on,
            "to": to.map(|o| o.id.clone()),
            "microphone": to.map(|o| o.microphone()),
            "outlets": self.outlets.iter().map(|o| json!({"id": o.id, "name": o.name, "cable": o.cable})).collect::<Vec<_>>(),
            "problem": self.problem,
            "jumps": stream.jumps,
            "dry": stream.dry,
            "moments": stream.moments,
            "busy": stream.busy,
        })
    }
}
