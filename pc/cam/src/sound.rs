//! The microphone's side of the room: where the phone's sound goes, and whether it goes anywhere at all.
use crate::ends::{Player, Speakers};
use crate::mic::{best, Outlet, Stream};
use serde_json::{json, Value};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

/// Looking for outlets takes a moment, so what was found counts for this long.
const FRESH: Duration = Duration::from_secs(4);

pub struct Sound {
    speakers: Arc<dyn Speakers>,
    stream: Arc<Mutex<Stream>>,
    /// Where it is played, and what stops that when it's dropped.
    playing: Option<(String, Box<dyn Player>)>,
    outlets: Vec<Outlet>,
    looked: Option<Instant>,
    /// The phone's microphone is on.
    on: bool,
    problem: Option<String>,
    /// When the newest sound was taken, by the phone's clock.
    newest: u32,
}

impl Sound {
    pub fn new(speakers: Arc<dyn Speakers>) -> Sound {
        let stream = Arc::default();
        Sound { speakers, stream, playing: None, outlets: vec![], looked: None, on: false, problem: None, newest: 0 }
    }

    fn look(&mut self) {
        if self.looked.is_none_or(|t| t.elapsed() > FRESH) {
            self.looked = Some(Instant::now());
            self.outlets = self.speakers.list()
        }
    }

    /// The phone's owner turned the microphone on or off there. It only stays on when there is somewhere to play it.
    pub fn switch(&mut self, on: bool, chosen: &str) {
        self.stream.lock().unwrap().stop();
        self.playing = None;
        self.problem = None;
        self.on = on;
        if on {
            self.looked = None;
            self.look();
            self.settle(chosen);
            self.on = self.playing.is_some()
        }
    }

    /// Plays it where it should be played by now.
    pub fn settle(&mut self, chosen: &str) {
        if !self.on {
            return;
        }
        self.look();
        let Some(to) = best(&self.outlets, chosen).cloned() else {
            self.playing = None;
            self.problem = Some("This PC has no virtual cable yet".into());
            return;
        };
        if self.playing.as_ref().is_some_and(|p| p.0 == to.id) {
            return;
        }
        self.playing = None;
        match self.speakers.play(&to.id, self.stream.clone()) {
            Ok(player) => (self.playing, self.problem) = (Some((to.id, player)), None),
            Err(e) => self.problem = Some(format!("{e:#}")),
        }
    }

    /// A piece of sound from the phone. False when there is nowhere to play it any more.
    pub fn hear(&mut self, taken: u32, samples: &[u8]) -> bool {
        if !self.on {
            return true;
        }
        if self.playing.as_ref().is_some_and(|p| !p.1.is_alive()) {
            self.switch(false, "");
            self.problem = Some("The output for the phone's sound is gone".into());
            return false;
        }
        self.newest = taken;
        self.stream.lock().unwrap().push(samples, taken as f64, self.speakers.now());
        true
    }

    /// A picture is out. The sound waits for it. `taken` is the lower half of the phone's clock.
    pub fn shown(&mut self, taken: u16) {
        if self.on && taken != 0 && self.newest != 0 {
            let apart = taken.wrapping_sub(self.newest as u16) as i16;
            self.stream.lock().unwrap().picture(self.newest as f64 + apart as f64, self.speakers.now())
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
    pub fn for_phone(&mut self, chosen: &str) -> Value {
        self.look();
        let to = best(&self.outlets, chosen);
        json!({"on": self.on, "to": to.map(|o| o.microphone()), "why": self.problem})
    }

    pub fn state(&mut self, chosen: &str) -> Value {
        self.look();
        let to = best(&self.outlets, chosen);
        json!({
            "on": self.on,
            "to": to.map(|o| o.id.clone()),
            "microphone": to.map(|o| o.microphone()),
            "cable": self.outlets.iter().any(|o| o.cable),
            "outlets": self.outlets.iter().map(|o| json!({"id": o.id, "name": o.name, "cable": o.cable})).collect::<Vec<_>>(),
            "problem": self.problem,
        })
    }
}
