//! Where it all comes together: compressed pictures from the phone come in, finished ones go to other programs.
//!
//! One thread draws. It sleeps for as long as there is nothing to do, and after a while without work it gives the
//! graphics card back. A second one waits for programs that open or close the camera.
mod drawing;

use crate::about::checked;
use crate::book::Book;
use crate::chooser::Chooser;
use crate::ends::{Eyes, Picture, Show, Speakers, Watcher};
use crate::mic::best;
use crate::scene::{Allowed, Director};
use crate::sound::Sound;
use crate::zoom::Zoom;
use anyhow::Result;
use linkwand_core::cam::{Back, Cam, Head};
use linkwand_studio::figure::Figure;
use linkwand_studio::look::Scene;
use linkwand_studio::out::Out;
use linkwand_studio::studio::{Source, Studio};
use serde_json::{json, Value};
use std::collections::VecDeque;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::PathBuf;
use std::sync::{Arc, Condvar, Mutex, MutexGuard};
use std::time::{Duration, Instant};

use drawing::Drawing;

/// Without a picture from the phone for this long, viewers get the away card instead of a frozen face.
const FROZEN: Duration = Duration::from_millis(1200);
/// The away card and the drawn person move slowly, so a few pictures a second are plenty.
const SLOW: Duration = Duration::from_millis(80);
/// The window asks for its preview again and again while it shows. This long without asking means it's gone.
const PAGE: Duration = Duration::from_millis(1500);
/// Programs often open a camera for a moment, only to see what it can do.
const GLANCE: Duration = Duration::from_millis(900);
/// The phone rests only when nobody has looked for a while.
const REST: Duration = Duration::from_secs(3);
/// After this long without work the graphics card is let go.
const IDLE: Duration = Duration::from_secs(20);
const SAVE: Duration = Duration::from_millis(400);
/// How wide the preview is, about, and how wide on the phone.
const PREVIEW: u32 = 960;
const PEEK: u32 = 320;
/// So many looks fit on one sheet.
const LOOKS: usize = 40;

pub type Tell = Box<dyn Fn(Value) + Send + Sync>;

pub struct Parts {
    pub folder: PathBuf,
    pub show: Arc<dyn Show>,
    pub eyes: Box<dyn Fn() -> Result<Box<dyn Eyes>> + Send + Sync>,
    pub speakers: Arc<dyn Speakers>,
    pub window: Tell,
    /// Reaches every paired phone that is connected, live or not.
    pub phones: Tell,
}

pub struct Room {
    pub(crate) parts: Parts,
    inner: Mutex<Inner>,
    /// Has a lock of its own, because sound doesn't wait for pictures. Where both are needed, `inner` comes first.
    sound: Mutex<Sound>,
    bell: Condvar,
}

/// The phone whose camera is on.
struct Live {
    run: u64,
    phone: String,
    back: Arc<Back>,
    /// What the phone says about itself: its lenses, zoom, heat and so on.
    about: Value,
    resting: bool,
    last_picture: Option<Instant>,
    /// The phone shows the finished picture too.
    peeks: bool,
    /// The phone draws a line around what others see of its picture, and what it heard of that last.
    outlines: bool,
    outline: Option<(Instant, Option<[f32; 4]>)>,
}

struct Coded {
    head: Head,
    bytes: Vec<u8>,
    at: Instant,
}

pub(crate) enum Job {
    /// Something in the book changed.
    Settings,
    React(String),
    /// The phone's camera is another one now, or gone.
    Forget,
}

#[derive(Default)]
pub(crate) struct Inner {
    pub(crate) book: Book,
    pub(crate) director: Director,
    unsaved: Option<Instant>,
    live: Option<Live>,
    runs: u64,
    coded: VecDeque<Coded>,
    jobs: Vec<Job>,
    watching: Vec<Watcher>,
    invite: Option<Instant>,
    invited: bool,
    /// When the window last asked for the preview.
    page: Option<Instant>,
    /// Gone once the window has it.
    preview: Option<Vec<u8>>,
    sheet: Sheet,
    needed: Option<Instant>,
    news: bool,
    numbers: Numbers,
    problem: Option<String>,
    card: String,
    zoom: Zoom,
    /// Somebody is in the picture.
    seen: bool,
    /// No usable graphics card, so the processor draws. That is only quick enough for the smaller picture.
    slow: bool,
}

/// The small looks that the window shows.
#[derive(Default)]
struct Sheet {
    names: Vec<String>,
    /// The one somebody points at.
    first: Option<usize>,
    asked: Option<Instant>,
    /// Gone once the window has it.
    ready: Option<Vec<u8>>,
}

impl Sheet {
    fn is_open(&self) -> bool {
        self.asked.is_some_and(|t| t.elapsed() < PAGE)
    }
}

/// How it's going, measured over the last second or so.
#[derive(Default, Clone)]
struct Numbers {
    since: Option<Instant>,
    pictures: u32,
    bytes: usize,
    late: f32,
    rate: f32,
    megabits: f32,
    delay: f32,
    looks: f32,
}

impl Numbers {
    fn count(&mut self, bytes: usize, pictures: u32, late: Duration) {
        self.pictures += pictures;
        self.bytes += bytes;
        self.late += late.as_secs_f32() * 1000.0 * pictures as f32;
        let since = *self.since.get_or_insert_with(Instant::now);
        let passed = since.elapsed().as_secs_f32();
        if passed >= 1.0 {
            self.rate = self.pictures as f32 / passed;
            self.megabits = self.bytes as f32 * 8.0 / 1e6 / passed;
            self.delay = self.late / self.pictures.max(1) as f32;
            (self.since, self.pictures, self.bytes, self.late) = (Some(Instant::now()), 0, 0, 0.0)
        }
    }
}

/// What the drawing thread does next.
struct Work {
    coded: VecDeque<Coded>,
    jobs: Vec<Job>,
    book: Book,
    draw: bool,
    news: bool,
    save: bool,
    rest: bool,
}

impl Inner {
    fn may(&self) -> Allowed {
        Allowed { tilt: self.book.tilt, cover: self.book.cover }
    }

    fn page_is_open(&self) -> bool {
        self.page.is_some_and(|t| t.elapsed() < PAGE)
    }

    fn is_needed(&self) -> bool {
        !self.watching.is_empty() || self.page_is_open() || self.live.as_ref().is_some_and(|l| l.peeks)
    }

    /// Whether pictures are coming from the phone right now.
    fn flows(&self) -> bool {
        let last = self.live.as_ref().and_then(|l| l.last_picture);
        last.is_some_and(|t| t.elapsed() < FROZEN)
    }

    pub(crate) fn scene(&self) -> Scene {
        if self.flows() || self.live.is_none() && self.watching.is_empty() {
            self.director.scene(self.may())
        } else {
            Scene::Away
        }
    }

    pub(crate) fn choose(&mut self, scene: Scene) {
        let may = self.may();
        self.director.choose(scene, may);
        self.news = true
    }

    /// Zooms to this, by the lens or here.
    pub(crate) fn zoom(&mut self, to: f32) -> bool {
        if self.live.is_none() {
            return false;
        }
        let desk = self.scene() == Scene::Desk;
        self.zoom.ask(to, desk, self.seen);
        self.settle_zoom();
        self.news = true;
        true
    }

    /// Tells the phone's lens what to do, when that is something new.
    fn settle_zoom(&mut self) {
        let desk = self.scene() == Scene::Desk;
        let Some(live) = &self.live else { return };
        if let Some(to) = self.zoom.for_lens(desk) {
            (live.back)(json!({"t": "do", "zoom": to}), vec![])
        }
    }

    pub(crate) fn changed(&mut self) {
        self.unsaved.get_or_insert_with(Instant::now);
        self.jobs.push(Job::Settings);
        self.news = true
    }

    pub(crate) fn add(&mut self, job: Job) {
        self.jobs.push(job)
    }

    /// Tells the phone to rest while nobody looks, and to go on when somebody does.
    fn settle_rest(&mut self, needed: bool) {
        let quiet = self.needed.is_none_or(|t| t.elapsed() > REST);
        let Some(live) = &mut self.live else { return };
        let rest = !needed && quiet;
        if live.resting != rest && (rest || needed) {
            live.resting = rest;
            (live.back)(json!({"t": "rest", "on": rest}), vec![]);
            self.news = true
        }
    }
}

impl Room {
    pub fn open(parts: Parts) -> Arc<Room> {
        let inner = Inner { book: Book::load(&parts.folder), ..Inner::default() };
        let room = Arc::new(Room { parts, inner: Mutex::new(inner), sound: Mutex::default(), bell: Condvar::new() });
        let (a, b) = (room.clone(), room.clone());
        std::thread::Builder::new().name("webcam".into()).spawn(move || Drawing::new(a).run()).expect("a thread");
        std::thread::Builder::new().name("webcam door".into()).spawn(move || b.mind_the_door()).expect("a thread");
        room
    }

    pub(crate) fn lock(&self) -> MutexGuard<'_, Inner> {
        self.inner.lock().unwrap_or_else(|broken| broken.into_inner())
    }

    fn sound(&self) -> MutexGuard<'_, Sound> {
        self.sound.lock().unwrap_or_else(|broken| broken.into_inner())
    }

    /// The microphone goes off. The phone hears of it with the next news.
    pub(crate) fn mute(&self) {
        self.sound().off();
        self.change(|i| i.news = true)
    }

    /// The owner of the phone has switched its microphone on there. It's on once there is somewhere to play it.
    fn listen(&self, run: u64) {
        let chosen = self.lock().book.mic.clone();
        let stream = self.sound().stream.clone();
        self.sound().silence();
        let outlets = self.parts.speakers.list();
        let how = best(&outlets, &chosen).map(|to| self.parts.speakers.play(&to.id, stream));
        self.change(|i| {
            let mut sound = self.sound();
            sound.outlets = outlets;
            // Opening it took a moment. Perhaps the phone has left meanwhile.
            if i.live.as_ref().is_some_and(|l| l.run == run) {
                sound.started(how)
            }
            i.news = true
        })
    }

    /// Another place was chosen for it.
    pub(crate) fn move_sound(&self) {
        let run = self.lock().live.as_ref().map(|l| l.run);
        let on = self.sound().on;
        if let Some(run) = run.filter(|_| on) {
            self.listen(run)
        }
    }

    /// Looks again for places to play sound into. Someone may just have installed a cable.
    pub(crate) fn find_outlets(&self) {
        let outlets = self.parts.speakers.list();
        let mut sound = self.sound();
        if sound.outlets != outlets {
            sound.outlets = outlets;
            drop(sound);
            self.change(|i| i.news = true)
        }
    }

    pub(crate) fn sound_level(&self) -> f32 {
        self.sound().level()
    }

    /// Changes something and wakes the drawing thread for it.
    pub(crate) fn change<T>(&self, f: impl FnOnce(&mut Inner) -> T) -> T {
        let result = f(&mut self.lock());
        self.bell.notify_all();
        result
    }

    /// Notices programs that open or close the camera.
    fn mind_the_door(&self) {
        let mut last = vec![];
        loop {
            let now = self.parts.show.watchers();
            if now != last {
                last = now.clone();
                self.change(|i| i.watched(now));
            }
            // Someone who crashed doesn't say goodbye, so while anybody looks it's checked now and then.
            self.parts.show.wait(Duration::from_secs(if last.is_empty() { 60 } else { 1 }));
        }
    }

    /// Pictures for the window: the preview and the looks as `raw` has them, and one's own backgrounds.
    pub fn file(&self, path: &str) -> Option<(Vec<u8>, &'static str)> {
        const RAW: &str = "application/octet-stream";
        let bytes = if path == "/cam.raw" {
            let mut i = self.lock();
            self.page_asks(&mut i);
            return Some((i.preview.take().unwrap_or_default(), RAW));
        } else if let Some(names) = path.strip_prefix("/looks/") {
            return Some((self.sheet(names), RAW));
        } else {
            let file = crate::book::picture(&self.parts.folder, path.strip_prefix("/own/")?)?;
            std::fs::read(file).ok()?
        };
        Some((bytes, "image/jpeg"))
    }

    /// As long as the window asks, there is something to draw for.
    fn page_asks(&self, i: &mut Inner) {
        if !i.page_is_open() {
            self.bell.notify_all()
        }
        i.page = Some(Instant::now())
    }

    /// The newest sheet of these looks, four abreast. Names stand between commas, and the one somebody points at has a
    /// `!` behind it. Nothing at all when the window has the newest one already. Asking keeps them moving.
    fn sheet(&self, names: &str) -> Vec<u8> {
        let mut i = self.lock();
        self.page_asks(&mut i);
        let sheet = &mut i.sheet;
        let given: Vec<&str> = names.split(',').filter(|n| !n.is_empty()).take(LOOKS).collect();
        sheet.first = given.iter().position(|n| n.ends_with('!'));
        let names: Vec<String> = given.iter().map(|n| n.trim_end_matches('!').into()).collect();
        if sheet.names != names {
            (sheet.names, sheet.ready) = (names, None)
        }
        sheet.asked = Some(Instant::now());
        sheet.ready.take().unwrap_or_default()
    }

    /// Sleeps until there is something to do.
    fn next(&self, idle_since: Option<Instant>, last_drawn: Option<Instant>) -> Work {
        let mut i = self.lock();
        loop {
            let needed = i.is_needed();
            if needed {
                i.needed = Some(Instant::now())
            }
            i.settle_rest(needed);
            self.settle_invite(&mut i);
            let flows = i.flows();
            // The next moments at which something has to happen even if nobody calls.
            let mut until: Vec<Instant> = vec![];
            let now = Instant::now();
            let mut draw = false;
            if needed && !flows {
                let next = last_drawn.map_or(now, |t| t + SLOW);
                draw = next <= now;
                until.push(next)
            }
            if let (true, Some(t)) = (flows, i.live.as_ref().and_then(|l| l.last_picture)) {
                until.push(t + FROZEN)
            }
            let save = i.unsaved.is_some_and(|t| t.elapsed() >= SAVE);
            until.extend(i.unsaved.map(|t| t + SAVE));
            let rest = !needed && idle_since.is_some_and(|t| t.elapsed() >= IDLE);
            until.extend(idle_since.filter(|_| !needed).map(|t| t + IDLE));
            until.extend(i.page.filter(|t| t.elapsed() < PAGE).map(|t| t + PAGE));
            until.extend(i.invite.map(|t| t + GLANCE));
            if i.live.as_ref().is_some_and(|l| !l.resting) && !needed {
                until.extend(i.needed.map(|t| t + REST))
            }
            let busy = !i.coded.is_empty() || !i.jobs.is_empty();
            if busy || draw || i.news || save || rest {
                if save {
                    i.unsaved = None
                }
                return Work {
                    coded: std::mem::take(&mut i.coded),
                    jobs: std::mem::take(&mut i.jobs),
                    book: i.book.clone(),
                    news: std::mem::take(&mut i.news),
                    draw,
                    save,
                    rest,
                };
            }
            i = match until.into_iter().min() {
                Some(t) => {
                    let most = t.saturating_duration_since(now) + Duration::from_millis(1);
                    self.bell.wait_timeout(i, most).unwrap_or_else(|broken| broken.into_inner()).0
                }
                None => self.bell.wait(i).unwrap_or_else(|broken| broken.into_inner()),
            }
        }
    }

    /// Tells the phone's owner that a program wants the camera. The phone starts it only if they say so there.
    fn settle_invite(&self, i: &mut Inner) {
        let looking = !i.watching.is_empty() && i.live.is_none();
        if !looking {
            i.invite = None;
            if std::mem::take(&mut i.invited) {
                (self.parts.phones)(json!({"t": "cam", "want": null}))
            }
        } else if i.invite.is_some_and(|t| t.elapsed() >= GLANCE) {
            i.invite = None;
            i.invited = true;
            (self.parts.phones)(json!({"t": "cam", "want": i.watching[0].name}))
        }
    }

    /// What the phone shows about the PC's end.
    fn for_phone(&self, i: &Inner) -> Value {
        json!({
            "t": "now",
            "scene": i.scene(),
            "covered": i.director.is_covered(),
            "watching": i.watching.iter().map(|w| w.name.clone()).collect::<Vec<_>>(),
            "look": i.book.studio.from,
            "looks": i.book.looks().iter().map(|n| json!({"id": n.id, "name": n.name})).collect::<Vec<_>>(),
            "lines": if i.slow { 720 } else { i.book.studio.lines },
            "tilt": i.book.tilt,
            "cover": i.book.cover,
            "zoom": i.zoom.state(i.scene() == Scene::Desk),
            "mic": self.sound().for_phone(&i.book.mic)
        })
    }
}

impl Inner {
    fn watched(&mut self, now: Vec<Watcher>) {
        if self.watching.is_empty() && !now.is_empty() && self.book.invite {
            self.invite = Some(Instant::now())
        }
        self.watching = now;
        self.news = true
    }
}

impl Cam for Room {
    fn start(&self, phone: &str, format: &Value, back: Back) -> Result<(u64, Value)> {
        self.stop("Another phone took over");
        let format = checked(format);
        Ok(self.change(|i| {
            i.runs += 1;
            let live = Live {
                run: i.runs,
                phone: phone.into(),
                back: Arc::new(back),
                about: format.clone(),
                resting: false,
                last_picture: None,
                peeks: false,
                outlines: false,
                outline: None,
            };
            i.live = Some(live);
            i.zoom.starts(phone, &format);
            i.seen = false;
            // Another phone's microphone isn't this one's.
            self.sound().off();
            i.director = Director::default();
            i.needed = Some(Instant::now());
            i.problem = None;
            i.news = true;
            let mut first = self.for_phone(i);
            first["t"] = json!("live");
            (i.runs, first)
        }))
    }

    fn picture(&self, run: u64, head: Head, coded: Vec<u8>) {
        if head.sound {
            if !self.sound().hear(head.number, &coded, self.parts.speakers.now()) {
                self.change(|i| i.news = true)
            }
            return;
        }
        self.change(|i| {
            if let Some(live) = i.live.as_mut().filter(|l| l.run == run) {
                live.last_picture = Some(Instant::now());
                i.coded.push_back(Coded { head, bytes: coded, at: Instant::now() })
            }
        })
    }

    fn heard(&self, run: u64, v: &Value) {
        // The first word of a phone is the moment to see where its sound could go.
        if std::mem::replace(&mut self.sound().looked_for, run) != run {
            self.find_outlets()
        }
        if v["t"] == "mic" && self.lock().live.as_ref().is_some_and(|l| l.run == run) {
            return if v["on"] == true { self.listen(run) } else { self.mute() };
        }
        let scene = || serde_json::from_value::<Scene>(v["to"].clone()).ok();
        self.change(|i| {
            let Some(live) = i.live.as_mut().filter(|l| l.run == run) else { return };
            match v["t"].as_str().unwrap_or("") {
                "about" => {
                    let about = checked(v);
                    let lens = about["lens"] != live.about["lens"];
                    i.zoom.told(&live.phone, &about);
                    live.about = about;
                    i.news = true;
                    if lens {
                        i.jobs.push(Job::Forget)
                    }
                }
                "peek" => live.peeks = v["on"] == true,
                "outline" => (live.outlines, live.outline) = (v["on"] == true, None),
                "tilt" => {
                    if let Some(s) = scene() {
                        i.director.moved(s);
                        i.news = true
                    }
                }
                "scene" => {
                    if let Some(s) = scene() {
                        i.choose(s)
                    }
                }
                "zoom" => {
                    i.zoom(v["to"].as_f64().unwrap_or(1.0) as f32);
                }
                "react" => i.jobs.push(Job::React(v["kind"].as_str().unwrap_or("").into())),
                "look" => {
                    if i.book.use_look(v["id"].as_str().unwrap_or("")).is_ok() {
                        i.changed()
                    }
                }
                "set" => {
                    // The phone may change what it shows switches for, and nothing else.
                    let lines = json!({"studio": {"lines": v["lines"]}});
                    let done = match (&v["lines"], &v["tilt"], &v["cover"]) {
                        (Value::Number(_), _, _) => i.book.patch(&lines),
                        (_, Value::Bool(on), _) => i.book.patch(&json!({"tilt": on})),
                        (_, _, Value::Bool(on)) => i.book.patch(&json!({"cover": on})),
                        _ => return,
                    };
                    if done.is_ok() {
                        i.changed()
                    }
                }
                _ => {}
            }
        })
    }

    fn end(&self, run: u64) {
        if self.lock().live.as_ref().is_some_and(|l| l.run == run) {
            self.sound().off()
        }
        self.change(|i| {
            if i.live.as_ref().is_some_and(|l| l.run == run) {
                i.live = None;
                i.coded.clear();
                i.jobs.push(Job::Forget);
                i.director = Director::default();
                i.news = true
            }
        })
    }

    fn stop(&self, why: &str) {
        self.sound().off();
        let live = self.change(|i| {
            i.coded.clear();
            i.news = true;
            i.live.take()
        });
        if let Some(live) = live {
            (live.back)(json!({"t": "stop", "why": why}), vec![])
        }
    }

    fn ui(&self, v: &Value) -> Result<Value> {
        crate::ask::answer(self, v)
    }

    fn state(&self) -> Value {
        let show = self.parts.show.state();
        let i = self.lock();
        let n = &i.numbers;
        let words = |name: &str| self.parts.folder.join(name).is_file();
        json!({
            "live": i.live.as_ref().map(|l| l.phone.clone()),
            "about": i.live.as_ref().map(|l| l.about.clone()),
            "resting": i.live.as_ref().is_some_and(|l| l.resting),
            "flows": i.flows(),
            "watching": i.watching.iter().map(|w| json!({"name": w.name, "w": w.size.0, "h": w.size.1})).collect::<Vec<_>>(),
            "scene": i.scene(),
            "chosen": i.director.is_chosen(),
            "covered": i.director.is_covered(),
            "book": i.book,
            "looks": i.book.looks(),
            "pictures": crate::book::pictures(&self.parts.folder),
            "words": {"tag": words("tag.png"), "away": words("away.png")},
            "numbers": {"looks": n.looks, "rate": n.rate, "megabits": n.megabits, "delay": n.delay},
            "problem": i.problem,
            "card": i.card,
            "slow": i.slow,
            "zoom": i.zoom.state(i.scene() == Scene::Desk),
            "mic": self.sound().state(&i.book.mic),
            "show": show
        })
    }
}

impl Room {
    /// Passes a wish on to the live phone: zoom, lens, torch and so on. False when there is none.
    pub(crate) fn to_phone(&self, mut v: Value) -> bool {
        v["t"] = json!("do");
        let i = self.lock();
        i.live.as_ref().inspect(|l| (l.back)(v, vec![])).is_some()
    }

    /// Asks the phone's owner to start the camera.
    pub(crate) fn invite(&self, name: &str) {
        self.change(|i| {
            if i.live.is_none() {
                i.invited = !i.watching.is_empty();
                (self.parts.phones)(json!({"t": "cam", "want": name}))
            }
        })
    }
}
