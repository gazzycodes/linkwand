//! Stand-ins for the parts that are Windows, so all the rest runs and is tested on any computer. Never in what people
//! install.
use crate::ends::{Eyes, Picture, Player, Show, Speakers, Watcher};
use crate::mic::{alike, measure, Outlet, Stream, RATE};
use crate::sps;
use anyhow::{Context, Result};
use linkwand_studio::out::Out;
use openh264::decoder::{Decoder, DecoderConfig, Flush};
use openh264::formats::YUVSource;
use openh264::OpenH264API;
use serde_json::{json, Value};
use std::collections::VecDeque;
use std::io::Write;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::sync::{Arc, Condvar, Mutex};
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
        let read = self
            .decoder
            .decode(coded)
            .inspect_err(|e| eprintln!("{} bytes from the phone can't be read: {e}", coded.len()));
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
    pub cable: Arc<Cable>,
    /// Which picture of the test film was shown when, by the cable's clock.
    seen: Mutex<VecDeque<(u32, f64)>>,
}

/// The number that each picture of the test film carries in its top edge, as 16 bright or dark fields.
fn number(picture: &Out) -> u32 {
    let (w, row) = (picture.width as usize, picture.height as usize / 25);
    let bit = |i: usize| picture.bytes.get(row * w + (i * 2 + 1) * w / 80).is_some_and(|v| *v > 128);
    (0..16).filter(|i| bit(*i)).map(|i| 1 << i).sum()
}

impl Show for Memory {
    fn show(&self, picture: &Out) {
        let mut seen = self.seen.lock().unwrap();
        seen.push_back((number(picture), self.cable.now()));
        if seen.len() > 900 {
            seen.pop_front();
        }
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
        if let Some(there) = v["cable"].as_bool() {
            self.cable.there.store(there, Relaxed)
        }
        if v["claps"] == true {
            return Ok(self.cable.claps(&self.seen.lock().unwrap()));
        }
        if let Some(file) = v["like"].as_str() {
            return Ok(self.cable.like(&std::fs::read(file)?));
        }
        if v["heard"] == true {
            return Ok(self.cable.report());
        }
        let now = self.now.lock().unwrap();
        if let Some(file) = v["save"].as_str() {
            now.0.to_rgb(now.0.width.max(2)).save(file)?
        }
        let age = now.2.map(|t| t.elapsed().as_millis() as u64);
        Ok(json!({"count": now.1, "width": now.0.width, "height": now.0.height, "age": age}))
    }
}

/// A cable that keeps what was played into it. Tests can pull it out, and look for clicks and gaps in the sound.
pub struct Cable {
    pub there: AtomicBool,
    pub heard: Arc<Mutex<Vec<f32>>>,
    /// When the last of it was heard.
    end: Arc<Mutex<f64>>,
    began: Instant,
}

impl Default for Cable {
    fn default() -> Cable {
        Cable { there: AtomicBool::new(true), heard: Arc::default(), end: Arc::default(), began: Instant::now() }
    }
}

impl Cable {
    /// How the last two seconds sound, and how much there was in all.
    fn report(&self) -> Value {
        let all = self.heard.lock().unwrap();
        let mut told = measure(&all[all.len().saturating_sub(RATE * 2)..]);
        told["seconds"] = json!(all.len() as f32 / RATE as f32);
        told
    }

    /// How much the last six seconds are like a plain sound file: 48000 samples a second, one channel.
    fn like(&self, file: &[u8]) -> Value {
        let recording: Vec<f32> =
            file[44..].chunks_exact(2).map(|b| i16::from_le_bytes([b[0], b[1]]) as f32 / 32768.0).collect();
        let last = {
            let all = self.heard.lock().unwrap();
            all[all.len().saturating_sub(RATE * 6)..].to_vec()
        };
        let l = alike(&last, &recording);
        json!({"least": l.least, "half": l.half, "worst": l.worst, "bad": l.bad, "pieces": l.pieces})
    }

    /// The test phone claps each time its film begins. How much later than the picture is that heard, in milliseconds?
    fn claps(&self, seen: &VecDeque<(u32, f64)>) -> Value {
        let (all, end) = (self.heard.lock().unwrap(), *self.end.lock().unwrap());
        let (mut later, mut tones, mut quiet) = (vec![], vec![], 0);
        for (i, v) in all.iter().enumerate() {
            if v.abs() > 0.05 && quiet > RATE / 5 {
                let clap = end - (all.len() - i) as f64 * 1000.0 / RATE as f64;
                // Slow computers leave pictures out, so each of the first second tells when the film began.
                let began = seen.iter().filter(|s| s.0 < 30).map(|s| s.1 - s.0 as f64 * 1000.0 / 30.0);
                let near: Vec<f64> = began.filter(|b| (clap - b).abs() < 800.0).collect();
                if near.len() > 2 {
                    let after = clap - near.iter().sum::<f64>() / near.len() as f64;
                    // A clap is over at once. What goes on is the tone from before, and that begins whenever it likes.
                    let goes_on = all[i..].iter().skip(RATE / 20).take(RATE / 20).any(|v| v.abs() > 0.05);
                    if goes_on { &mut tones } else { &mut later }.push(after)
                }
            }
            quiet = if v.abs() > 0.05 { 0 } else { quiet + 1 }
        }
        let mean = later.iter().sum::<f64>() / later.len().max(1) as f64;
        let most = later.iter().fold(0.0f64, |m, v| m.max((v - mean).abs()));
        json!({"claps": later.len(), "later": mean, "apart": most, "each": later, "tones": tones})
    }
}

struct Playing(Arc<AtomicBool>);

impl Drop for Playing {
    fn drop(&mut self) {
        self.0.store(false, Relaxed)
    }
}

impl Player for Playing {
    fn is_alive(&self) -> bool {
        self.0.load(Relaxed)
    }
}

impl Speakers for Cable {
    fn list(&self) -> Vec<Outlet> {
        let mut all = vec![Outlet::new("speakers".into(), "Speakers (Test)".into())];
        if self.there.load(Relaxed) {
            all.push(Outlet::new("cable".into(), "CABLE Input (Test Virtual Cable)".into()))
        }
        all
    }

    fn play(&self, _: &str, stream: Arc<Mutex<Stream>>) -> Result<Box<dyn Player>> {
        let on = Arc::new(AtomicBool::new(true));
        let (going, heard, end, began) = (on.clone(), self.heard.clone(), self.end.clone(), self.began);
        heard.lock().unwrap().clear();
        std::thread::spawn(move || {
            let mut played = 0;
            let start = Instant::now();
            while going.load(Relaxed) {
                // Like a real output it is always filled up to 30 ms.
                let heard_so_far = (start.elapsed().as_secs_f64() * RATE as f64) as usize;
                let mut piece = vec![0.0; (heard_so_far + RATE * 30 / 1000).saturating_sub(played)];
                let ahead = played.saturating_sub(heard_so_far) as f64 * 1000.0 / RATE as f64;
                let now = began.elapsed().as_secs_f64() * 1000.0;
                stream.lock().unwrap().pull(&mut piece, now, ahead);
                played += piece.len();
                let mut all = heard.lock().unwrap();
                *end.lock().unwrap() = now + ahead + piece.len() as f64 * 1000.0 / RATE as f64;
                all.extend(piece);
                let extra = all.len().saturating_sub(RATE * 30);
                all.drain(..extra);
                drop(all);
                std::thread::sleep(Duration::from_millis(10))
            }
        });
        Ok(Box::new(Playing(on)))
    }

    fn now(&self) -> f64 {
        self.began.elapsed().as_secs_f64() * 1000.0
    }
}
