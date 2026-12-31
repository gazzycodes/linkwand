//! Keeps the link to every paired phone alive, moves things across, and answers both the phone and the window.
mod meet;
mod moves;
mod reach;
mod serve;
mod talk;
mod window;

use crate::{
    cam,
    config::{self, Config, Phone},
    desk::{Clip, Desk, Event},
    files::{self, Memo, Progress},
    find,
    frame::{self, Frame},
    id::{b64, random, sha256, unb64, Identity},
    input::{self, Held},
    pair::{self, Offer},
    tls,
};
use anyhow::{bail, Context, Result};
use serde_json::{json, Value};
use std::collections::{HashMap, VecDeque};
use std::net::SocketAddr;
use std::path::{Path, PathBuf};
use std::sync::{
    atomic::{AtomicBool, AtomicU64, Ordering::Relaxed},
    Arc, Mutex, Weak,
};
use std::time::{Duration, Instant};
use tokio::{
    net::{TcpStream, UdpSocket},
    sync::{broadcast, mpsc, oneshot, Notify},
    time::{sleep, timeout},
};
use tokio_rustls::{server::TlsStream, TlsAcceptor};

use meet::*;
pub use moves::Move;
use moves::*;
use talk::*;
pub use window::{thumb, web};

type Tls = TlsStream<TcpStream>;
type Out = mpsc::UnboundedSender<Frame>;

/// `may` is what the phone's owner allows: photos (all, some, none), files, notes, camera, background.
pub(crate) struct Live {
    tx: Out,
    addr: SocketAddr,
    name: Mutex<String>,
    may: Mutex<Value>,
    held: Mutex<Held>,
    model: String,
    awake: AtomicBool,
    since: i64,
    end: Notify,
    battery: Mutex<Value>,
    /// Whether its notifications come here at all. Older phones say nothing about it.
    notices: Mutex<Value>,
}

struct Side {
    tx: Out,
    wait: Mutex<HashMap<u64, oneshot::Sender<(Value, Vec<u8>)>>>,
}

/// Chosen folders: there or not, when that was last looked up, and whether somebody is looking right now. Then: did one
/// change?
#[derive(Default)]
struct Places(Mutex<HashMap<PathBuf, (bool, Option<Instant>, bool)>>, AtomicBool);

pub struct Engine {
    dir: PathBuf,
    me: Identity,
    pub desk: Arc<dyn Desk>,
    cfg: Mutex<Config>,
    saving: Mutex<()>,
    tls: Arc<rustls::ServerConfig>,
    pub(crate) live: Mutex<HashMap<String, Arc<Live>>>,
    sides: tokio::sync::Mutex<HashMap<String, Arc<Side>>>,
    pairing: Mutex<Option<Pairing>>,
    places: Arc<Places>,
    moves: Mutex<VecDeque<Arc<Move>>>,
    clips: Mutex<VecDeque<(i64, bool, Clip)>>,
    offers: Mutex<VecDeque<(String, Vec<PathBuf>)>>,
    /// What a grab gave to which phone. Only that can be fetched while seeing files is off.
    given: Mutex<VecDeque<(String, PathBuf)>>,
    last_clip: Mutex<([u8; 32], Option<Instant>)>,
    front: Mutex<Value>,
    media: Mutex<Value>,
    paused: AtomicBool,
    steer: Mutex<Option<Instant>>,
    aiming: Mutex<HashMap<String, (Instant, bool)>>,
    ui: broadcast::Sender<Value>,
    woke: Notify,
    next: AtomicU64,
    pub(crate) rt: tokio::runtime::Handle,
    find_port: u16,
    pub(crate) notices: crate::notices::Notices,
    /// A few transfers move at a time and the others wait their turn. All at once they would only get in each other's
    /// way.
    turns: tokio::sync::Semaphore,
}

pub fn now() -> i64 {
    files::millis(std::time::SystemTime::now())
}

fn hex(b: &[u8]) -> String {
    b.iter().map(|x| format!("{x:02x}")).collect()
}

impl Engine {
    pub fn start(dir: &Path, desk: Arc<dyn Desk>, mut events: mpsc::UnboundedReceiver<Event>) -> Result<Arc<Engine>> {
        Self::start_at(dir, desk, &mut events, find::PORT).inspect(|e| {
            let w = Arc::downgrade(e);
            e.rt.spawn(async move {
                while let Some(x) = events.recv().await {
                    let Some(e) = w.upgrade() else { break };
                    e.event(x)
                }
            });
        })
    }

    fn start_at(
        dir: &Path,
        desk: Arc<dyn Desk>,
        _: &mut mpsc::UnboundedReceiver<Event>,
        find_port: u16,
    ) -> Result<Arc<Engine>> {
        let (cfg, me) = config::load(dir, &*desk)?;
        let (ui, _) = broadcast::channel(256);
        let e = Arc::new_cyclic(|w: &Weak<Engine>| {
            let w = w.clone();
            let allowed = Arc::new(move |p: &[u8; 32]| {
                w.upgrade().is_some_and(|e| {
                    let h = hex(p);
                    e.cfg.lock().unwrap().phones.iter().any(|x| x.id == h)
                        || e.pairing.lock().unwrap().as_ref().is_some_and(|p| p.offer.fresh())
                })
            });
            Engine {
                dir: dir.into(),
                tls: tls::config(&me, allowed).expect("tls"),
                me,
                desk,
                cfg: Mutex::new(cfg),
                saving: Default::default(),
                live: Default::default(),
                sides: Default::default(),
                pairing: Default::default(),
                moves: Default::default(),
                clips: Default::default(),
                offers: Default::default(),
                given: Default::default(),
                last_clip: Mutex::new(([0; 32], None)),
                front: Mutex::new(Value::Null),
                media: Mutex::new(Value::Null),
                paused: AtomicBool::new(false),
                steer: Default::default(),
                aiming: Default::default(),
                ui,
                places: Default::default(),
                woke: Notify::new(),
                next: AtomicU64::new(1),
                rt: tokio::runtime::Handle::current(),
                find_port,
                notices: Default::default(),
                turns: tokio::sync::Semaphore::new(6),
            }
        });
        for p in e.cfg.lock().unwrap().phones.clone() {
            e.rt.spawn(e.clone().tend(p.id));
        }
        {
            let e = e.clone();
            e.rt.clone().spawn_blocking(move || {
                for d in [e.inbox(), e.album()] {
                    files::tidy(&d, 1)
                }
            });
        }
        let w = Arc::downgrade(&e);
        e.rt.spawn(async move {
            loop {
                sleep(Duration::from_millis(500)).await;
                let Some(e) = w.upgrade() else { break };
                e.tick()
            }
        });
        Ok(e)
    }

    pub fn listen(&self) -> broadcast::Receiver<Value> {
        self.ui.subscribe()
    }

    pub fn settings(&self) -> config::Settings {
        self.cfg.lock().unwrap().settings.clone()
    }

    pub fn paused(&self) -> bool {
        self.paused.load(Relaxed)
    }

    pub(crate) fn poke(&self) {
        let _ = self.ui.send(json!({"t": "changed"}));
    }

    pub(crate) fn tell(&self, v: Value) {
        let _ = self.ui.send(v);
    }

    fn phone(&self, id: &str) -> Option<Phone> {
        self.cfg.lock().unwrap().phones.iter().find(|p| p.id == id).cloned()
    }

    /// One at a time from the change to the written file, so two changes at once can't trip over each other or land in
    /// the wrong order.
    pub(crate) fn edit(&self, f: impl FnOnce(&mut Config)) -> Result<()> {
        let _one = self.saving.lock().unwrap();
        let c = {
            let mut c = self.cfg.lock().unwrap();
            f(&mut c);
            c.clone()
        };
        config::save(&self.dir, &c)
    }

    fn all(&self) -> Vec<Arc<Live>> {
        self.live.lock().unwrap().values().cloned().collect()
    }

    fn say(&self, awake: bool, v: Value) {
        for l in self.all() {
            if !awake || l.awake.load(Relaxed) {
                let _ = l.tx.send(Frame::msg(v.clone()));
            }
        }
    }

    /// The folder that is always there.
    fn usual(&self) -> PathBuf {
        let d = self.desk.downloads();
        let _ = std::fs::create_dir_all(&d);
        d
    }

    /// Where files from the phone go: the folder chosen in Settings, else the usual one.
    pub fn inbox(&self) -> PathBuf {
        self.settings().inbox.filter(|p| self.there(p)).unwrap_or_else(|| self.usual())
    }

    /// The same for loose photos and videos. With no folder of their own they lie with the files.
    fn album(&self) -> PathBuf {
        self.settings().photos.filter(|p| self.there(p)).unwrap_or_else(|| self.inbox())
    }

    /// Is a chosen folder there? Looked up aside, since a drive that is gone can take Windows many seconds to notice.
    fn there(&self, p: &Path) -> bool {
        let mut m = self.places.0.lock().unwrap();
        let (ok, at, busy) = m.get(p).copied().unwrap_or((true, None, false));
        if !busy && at.is_none_or(|t: Instant| t.elapsed() > Duration::from_secs(30)) {
            m.insert(p.into(), (ok, at, true));
            drop(m);
            let (all, p) = (self.places.clone(), p.to_path_buf());
            std::thread::spawn(move || {
                let now = p.is_dir();
                all.0.lock().unwrap().insert(p, (now, Some(Instant::now()), false));
                if now != ok {
                    all.1.store(true, Relaxed)
                }
            });
        }
        ok
    }

    /// Where a batch really goes, looked at right now, and in words what had to go somewhere else than chosen.
    fn route(&self, dir: Option<PathBuf>) -> files::Into {
        let s = self.settings();
        let mut lost: Vec<PathBuf> = vec![];
        let mut see = |p: Option<PathBuf>| {
            p.filter(|p| {
                let ok = files::writable(p);
                if !ok && !lost.contains(p) {
                    lost.push(p.clone())
                }
                ok
            })
        };
        let to = if let Some(d) = see(dir.clone()) {
            files::Into::all(&d)
        } else {
            let f = see(s.inbox).unwrap_or_else(|| self.usual());
            let p = see(s.photos);
            files::Into { photos: p, files: f, note: String::new() }
        };
        let how = lost.iter().map(|p| p.display().to_string()).collect::<Vec<_>>().join(" and ");
        let mut to = to;
        if !how.is_empty() {
            to.note = format!("{how} couldn't be used, so this went to {}", to.files.display())
        }
        to
    }

    // ---- reaching the phone ----

    /// Which way copies go by themselves: `out` is from this PC to the phone.
    pub fn share(&self, out: bool, on: bool) -> Result<()> {
        self.edit(|c| c.settings.turn(out, on, now()))?;
        self.tell_phones();
        self.poke();
        Ok(())
    }

    pub fn pause(&self, on: bool) {
        self.paused.store(on, Relaxed);
        if on {
            self.stop_cam("Paused on the PC");
            self.notices_wipe(None)
        }
        if on {
            for l in self.all() {
                self.let_go(&l)
            }
            self.desk.steering(false);
            *self.steer.lock().unwrap() = None;
            let _ = self.desk.aim(false);
        }
        self.tell_phones();
        self.poke();
        self.desk.note(if on { "paused" } else { "resumed" }, "")
    }

    fn stop_cam(&self, why: &str) {
        if let Some(c) = self.desk.cam() {
            c.stop(why)
        }
    }

    /// Unpairs: the phone is turned away from this moment on, also if it's connected right now.
    pub fn forget(&self, id: &str) {
        let _ = self.edit(|c| c.phones.retain(|p| p.id != id));
        self.stop_cam("This phone was unpaired");
        self.notices_wipe(Some(id));
        if let Some(l) = self.live.lock().unwrap().remove(id) {
            let _ = l.tx.send(Frame::msg(json!({"t": "bye"})));
            let rt = self.rt.clone();
            rt.spawn(async move {
                sleep(Duration::from_millis(300)).await;
                l.end.notify_one()
            });
        }
        for m in self.moves.lock().unwrap().iter() {
            if m.phone == id {
                m.p.stop.store(true, Relaxed)
            }
        }
        self.poke()
    }

    // ---- questions from the phone ----

    // ---- things this PC asks the phone ----

    // ---- pairing ----

    // ---- the window ----
}

/// Where the phone's side of this app is.
const OTHER: &str = "another phone answered";

/// An error in words for the phone. Windows adds its own number, which helps nobody there.
fn said(e: &anyhow::Error) -> String {
    let full = e.chain().any(|c| {
        c.downcast_ref::<std::io::Error>()
            .is_some_and(|i| matches!(i.kind(), std::io::ErrorKind::StorageFull | std::io::ErrorKind::QuotaExceeded))
    });
    if full {
        return "Not enough space on the PC".into();
    }
    if e.chain()
        .any(|c| c.downcast_ref::<std::io::Error>().is_some_and(|i| i.kind() == std::io::ErrorKind::FileTooLarge))
    {
        return "The drive on the PC can't hold a file that large".into();
    }
    let t = format!("{e:#}");
    t.split(" (os error").next().unwrap_or(&t).chars().take(300).collect()
}

async fn refuse(t: &mut Tls, why: &str) -> Result<()> {
    frame::write(t, &Frame::msg(json!({"err": why}))).await?;
    let _ = timeout(Duration::from_secs(2), async { while frame::read(t).await.is_ok() {} }).await;
    bail!("{why}")
}
