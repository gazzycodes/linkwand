//! Stand-ins for the parts that are Windows, so all the rest runs and is tested on any computer. Never in what people
//! install.
use crate::ends::{Eyes, Picture, Show, Watcher};
use crate::sps;
use anyhow::{Context, Result};
use serde_json::{json, Value};
use sidekick_studio::out::Out;
use std::io::{Read, Write};
use std::path::PathBuf;
use std::process::{Child, ChildStdin, Command, Stdio};
use std::sync::mpsc::{channel, Receiver};
use std::sync::{Condvar, Mutex};
use std::time::{Duration, Instant};

/// Has ffmpeg read the pictures.
pub struct Ffmpeg {
    child: Child,
    to: ChildStdin,
    from: Receiver<Vec<u8>>,
    about: sps::About,
}

impl Ffmpeg {
    fn start(about: sps::About) -> Result<Ffmpeg> {
        let mut command = Command::new("ffmpeg");
        command.args(["-loglevel", "error", "-fflags", "nobuffer", "-flags", "low_delay", "-probesize", "32"]);
        command.args(["-analyzeduration", "0", "-f", "h264", "-i", "pipe:0", "-f", "rawvideo", "-pix_fmt"]);
        command.args([if about.colours.full { "yuvj420p" } else { "yuv420p" }, "-fps_mode", "passthrough", "pipe:1"]);
        let mut child = command.stdin(Stdio::piped()).stdout(Stdio::piped()).spawn().context("no ffmpeg here")?;
        let to = child.stdin.take().context("no way in")?;
        let mut out = child.stdout.take().context("no way out")?;
        let (tx, from) = channel();
        std::thread::spawn(move || {
            let mut picture = vec![0; about.width * about.height * 3 / 2];
            while out.read_exact(&mut picture).is_ok() && tx.send(picture.clone()).is_ok() {}
        });
        Ok(Ffmpeg { child, to, from, about })
    }
}

impl Drop for Ffmpeg {
    fn drop(&mut self) {
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

pub struct FfmpegEyes {
    ffmpeg: Option<Ffmpeg>,
    /// Keeps everything the phone sent, for a look afterwards.
    record: Option<PathBuf>,
}

impl FfmpegEyes {
    pub fn new(record: Option<PathBuf>) -> FfmpegEyes {
        FfmpegEyes { ffmpeg: None, record }
    }
}

impl Eyes for FfmpegEyes {
    fn read(&mut self, coded: &[u8], into: &mut Picture) -> Result<bool> {
        if let Some(file) = &self.record {
            let mut f = std::fs::OpenOptions::new().create(true).append(true).open(file)?;
            f.write_all(coded)?
        }
        if let Some(about) = sps::about(coded) {
            if self.ffmpeg.as_ref().is_none_or(|f| f.about != about) {
                self.ffmpeg = Some(Ffmpeg::start(about)?)
            }
        }
        let ffmpeg = self.ffmpeg.as_mut().context("the stream doesn't begin at its beginning")?;
        ffmpeg.to.write_all(coded)?;
        ffmpeg.to.flush()?;
        let mut newest = ffmpeg.from.recv_timeout(Duration::from_millis(12)).ok();
        newest = ffmpeg.from.try_iter().last().or(newest);
        let Some(planes) = newest else { return Ok(false) };
        let (w, h) = (ffmpeg.about.width, ffmpeg.about.height);
        (into.width, into.height, into.stride, into.colours) = (w, h, w, ffmpeg.about.colours);
        into.light = planes[..w * h].to_vec();
        let (blue, red) = planes[w * h..].split_at(w * h / 4);
        into.tint = blue.iter().zip(red).flat_map(|(b, r)| [*b, *r]).collect();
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
