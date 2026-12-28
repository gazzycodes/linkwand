//! Stand-ins for the parts that are Windows, so all the rest runs and is tested on any computer. Never in what people
//! install.
use crate::ends::{Eyes, Picture, Show, Watcher};
use crate::sps;
use anyhow::{Context, Result};
use openh264::decoder::{Decoder, DecoderConfig, Flush};
use openh264::formats::YUVSource;
use openh264::OpenH264API;
use serde_json::{json, Value};
use sidekick_studio::out::Out;
use std::io::Write;
use std::path::PathBuf;
use std::sync::{Condvar, Mutex};
use std::time::{Duration, Instant};

/// Reads the phone's video with a decoder that runs anywhere.
pub struct SoftEyes {
    decoder: Decoder,
    about: Option<sps::About>,
    /// Keeps everything the phone sent, for a look afterwards.
    record: Option<PathBuf>,
}

impl SoftEyes {
    pub fn new(record: Option<PathBuf>) -> Result<SoftEyes> {
        let options = DecoderConfig::new().flush_after_decode(Flush::NoFlush);
        Ok(SoftEyes { decoder: Decoder::with_api_config(OpenH264API::from_source(), options)?, about: None, record })
    }
}

impl Eyes for SoftEyes {
    fn read(&mut self, coded: &[u8], into: &mut Picture) -> Result<bool> {
        if let Some(file) = &self.record {
            let mut f = std::fs::OpenOptions::new().create(true).append(true).open(file)?;
            f.write_all(coded)?
        }
        self.about = sps::about(coded).or(self.about);
        let about = self.about.context("the stream doesn't begin at its beginning")?;
        let read = self.decoder.decode(coded).inspect_err(|e| eprintln!("{} bytes from the phone can't be read: {e}", coded.len()));
        let Some(picture) = read? else { return Ok(false) };
        let ((w, h), (light, colour, _)) = (picture.dimensions(), picture.strides());
        (into.width, into.height, into.stride, into.colours) = (w, h, w, about.colours);
        into.light.clear();
        into.tint.clear();
        for y in 0..h {
            into.light.extend_from_slice(&picture.y()[y * light..][..w])
        }
        for y in 0..h / 2 {
            let (blue, red) = (&picture.u()[y * colour..][..w / 2], &picture.v()[y * colour..][..w / 2]);
            into.tint.extend(blue.iter().zip(red).flat_map(|(b, r)| [*b, *r]))
        }
        Ok(true)
    }
}

/// Keeps the newest picture in memory. Tests say who looks.
#[derive(Default)]
pub struct Memory {
    now: Mutex<(Out, u64, Option<Instant>)>,
    looking: Mutex<Vec<Watcher>>,
    bell: Condvar,
}

impl Show for Memory {
    fn show(&self, picture: &Out) {
        let mut now = self.now.lock().unwrap();
        now.0.clone_from(picture);
        now.1 += 1;
        now.2 = Some(Instant::now())
    }

    fn watchers(&self) -> Vec<Watcher> {
        self.looking.lock().unwrap().clone()
    }

    fn wait(&self, most: Duration) {
        let guard = self.looking.lock().unwrap();
        drop(self.bell.wait_timeout(guard, most.min(Duration::from_millis(200))))
    }

    fn state(&self) -> Value {
        json!({"way": "older", "can": true})
    }

    fn ask(&self, v: &Value) -> Result<Value> {
        if let Some(names) = v["watch"].as_array() {
            let names = names.iter().filter_map(|n| n.as_str());
            *self.looking.lock().unwrap() = names.map(|n| Watcher { name: n.into(), size: (1920, 1080) }).collect();
            self.bell.notify_all()
        }
        let now = self.now.lock().unwrap();
        if let Some(file) = v["save"].as_str() {
            now.0.to_rgb(now.0.width.max(2)).save(file)?
        }
        let age = now.2.map(|t| t.elapsed().as_millis() as u64);
        Ok(json!({"count": now.1, "width": now.0.width, "height": now.0.height, "age": age}))
    }
}
