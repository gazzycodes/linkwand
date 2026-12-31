//! Keeps the link to every paired phone alive, moves things across, and answers both the phone and the window.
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

pub struct Move {
    pub id: String,
    pub out: bool,
    pub phone: String,
    pub title: Mutex<String>,
    pub state: Mutex<&'static str>,
    pub err: Mutex<String>,
    pub p: Progress,
    pub got: Mutex<Vec<PathBuf>>,
    pub at: i64,
    paths: Vec<PathBuf>,
    into: Mutex<Option<String>>,
    what: Mutex<Option<(Value, Option<PathBuf>)>>,
    memo: tokio::sync::Mutex<Memo>,
    /// Why it can't go on. The phone may ask again before it has heard.
    no: Mutex<String>,
    rate: Mutex<(Instant, u64, f64)>,
}

/// Chosen folders: there or not, when that was last looked up, and whether somebody is looking right now. Then: did one
/// change?
#[derive(Default)]
struct Places(Mutex<HashMap<PathBuf, (bool, Option<Instant>, bool)>>, AtomicBool);

struct Pairing {
    /// Which search it belongs to. Closed and opened again there is a new one, and the old one ends.
    run: u64,
    offer: Offer,
    asking: Option<(String, String)>,
    answer: Option<oneshot::Sender<bool>>,
}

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

fn clip_hash(c: &Clip) -> [u8; 32] {
    match c {
        Clip::Text(t) => sha256(t.replace("\r\n", "\n").as_bytes()),
        Clip::Image(b) => sha256(b),
        Clip::Files(f) => sha256(format!("{f:?}").as_bytes()),
    }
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

    fn tick(&self) {
        if self.places.1.swap(false, Relaxed) {
            self.poke();
            self.tell_phones()
        }
        let quiet = {
            let mut s = self.steer.lock().unwrap();
            if s.is_some_and(|t| t.elapsed() > Duration::from_secs(3)) {
                *s = None;
                true
            } else {
                false
            }
        };
        if quiet {
            self.desk.steering(false);
            self.poke()
        }
        // The markers vanish by themselves if the phone stops asking for them.
        let gone = {
            let mut a = self.aiming.lock().unwrap();
            let was = a.values().any(|x| x.1);
            for x in a.values_mut() {
                x.1 &= x.0.elapsed() < Duration::from_secs(4)
            }
            was && !a.values().any(|x| x.1)
        };
        if gone {
            let _ = self.desk.aim(false);
        }
        let old = {
            let mut p = self.pairing.lock().unwrap();
            if p.as_ref().is_some_and(|x| !x.offer.fresh() && x.asking.is_none()) {
                let run = p.as_ref().map_or(0, |x| x.run);
                *p = Some(Pairing {
                    run,
                    offer: Offer::new(self.me.print(), &self.desk.name()),
                    asking: None,
                    answer: None,
                });
                true
            } else {
                false
            }
        };
        if old {
            self.poke()
        }
        self.notices_tick();
        if self.moves.lock().unwrap().iter().any(|m| *m.state.lock().unwrap() == "go") {
            self.tell(json!({"t": "moves", "moves": self.moves_json()}))
        }
    }

    // ---- reaching the phone ----

    async fn reach(&self, key: &[u8], last: Option<&str>, sweep: bool, wait: Duration) -> Option<SocketAddr> {
        let s = UdpSocket::bind("0.0.0.0:0").await.ok()?;
        let _ = s.set_broadcast(true);
        let (nonce, p) = find::probe(key);
        if let Some(ip) = last.and_then(|l| l.parse::<std::net::IpAddr>().ok()) {
            let _ = s.send_to(&p, (ip, self.find_port)).await;
        }
        // Asking a whole network can take seconds when nobody lives at most of its addresses, so answers are heard
        // while the questions still go out.
        let ask = async {
            for (i, mut t) in find::targets(sweep).into_iter().enumerate() {
                t.set_port(self.find_port);
                let _ = s.send_to(&p, t).await;
                if i % 32 == 31 {
                    sleep(Duration::from_millis(4)).await
                }
            }
        };
        tokio::pin!(ask);
        let mut asked = false;
        let mut end = tokio::time::Instant::now() + Duration::from_secs(20);
        let mut b = [0u8; 128];
        loop {
            let heard = tokio::select! {
                _ = &mut ask, if !asked => {
                    asked = true;
                    end = tokio::time::Instant::now() + wait;
                    continue;
                }
                r = tokio::time::timeout_at(end, s.recv_from(&mut b)) => r,
            };
            match heard {
                Ok(Ok((n, from))) => {
                    if let Some(port) = find::check_reply(key, &nonce, &b[..n]) {
                        return Some(SocketAddr::new(from.ip(), port));
                    }
                }
                // Windows reports "nobody there" for one address as an error on the socket. The others may still
                // answer.
                Ok(Err(_)) => sleep(Duration::from_millis(2)).await,
                Err(_) => return None,
            }
        }
    }

    /// Calls a phone. When it isn't `want`, it hears nothing: a phone that is greeted by its PC takes that for a new
    /// line and drops the one it has.
    async fn call(&self, to: SocketAddr, want: Option<&str>, hello: Value) -> Result<(Tls, String)> {
        let c = timeout(Duration::from_secs(3), TcpStream::connect(to)).await.context("no answer")??;
        c.set_nodelay(true)?;
        let _ = socket2::SockRef::from(&c).set_tcp_keepalive(
            &socket2::TcpKeepalive::new().with_time(Duration::from_secs(60)).with_interval(Duration::from_secs(10)),
        );
        let mut t = timeout(Duration::from_secs(10), TlsAcceptor::from(self.tls.clone()).accept(c))
            .await
            .context("no answer")??;
        let print = t
            .get_ref()
            .1
            .peer_certificates()
            .and_then(|c| c.first())
            .map(|c| hex(&sha256(c)))
            .context("no certificate")?;
        if want.is_some_and(|w| w != print) {
            bail!(OTHER)
        }
        let mut h = hello;
        h["v"] = json!(1);
        h["name"] = json!(self.desk.name());
        frame::write(&mut t, &Frame::msg(h)).await?;
        Ok((t, print))
    }

    async fn tend(self: Arc<Self>, id: String) {
        let mut round = 0u32;
        loop {
            let Some(p) = self.phone(&id) else { return };
            let mut to: Vec<SocketAddr> = vec![];
            if round % 2 == 0 {
                to.extend(self.cfg.lock().unwrap().addrs.iter().filter_map(|a| a.parse::<SocketAddr>().ok()))
            }
            let key = unb64(&p.find).unwrap_or_default();
            // Paired anew, awake again or on another network: then this search is the wrong one, and the next starts at
            // once.
            let found = tokio::select! {
                a = self.reach(&key, p.last.as_deref(), sweeps(round), Duration::from_millis(900)) => a,
                _ = self.woke.notified() => {
                    round = 0;
                    continue;
                }
            };
            if let Some(a) = found {
                to.insert(0, a)
            }
            for a in to {
                match self
                    .call(
                        a,
                        Some(&id),
                        json!({
                            "kind": "main",
                            "os": std::env::consts::OS,
                            "settings": self.told()
                        }),
                    )
                    .await
                {
                    Ok((t, _)) => {
                        let began = Instant::now();
                        if let Err(e) = self.clone().stay(&p, a, t).await {
                            self.tell(json!({"t": "log", "text": format!("{}: {e:#}", p.name)}))
                        }
                        round = if began.elapsed() > Duration::from_secs(5) { 0 } else { round };
                        break;
                    }
                    Err(e) if e.to_string() == OTHER => {}
                    Err(e) => self.tell(json!({"t": "log", "text": format!("{a}: {e:#}")})),
                }
            }
            round += 1;
            tokio::select! {
                _ = sleep(Duration::from_millis(if round < 30 { 700 } else { 2500 })) => {}
                _ = self.woke.notified() => {
                    round = 0
                }
            }
        }
    }

    fn told(&self) -> Value {
        let s = self.settings();
        json!({
            "control": s.control,
            "browse": s.browse,
            "change": s.change,
            "grab": s.grab,
            "shots": s.shots,
            "clip": s.clip_in,
            "webcam": s.webcam && self.desk.cam().is_some(),
            "notices": s.notices,
            "share": s.share(),
            "into": short(&self.inbox()),
            "album": short(&self.album()),
            "paused": self.paused()
        })
    }

    fn tell_phones(&self) {
        self.say(false, json!({"t": "settings", "settings": self.told()}));
    }

    /// The phone turned one of the clipboard's switches, maybe while the two were apart.
    fn shared(&self, v: &Value) {
        let mut s = self.settings();
        if s.merge(v) {
            let _ = self.edit(|c| {
                c.settings.merge(v);
            });
            self.tell_phones();
            self.poke()
        }
    }

    async fn stay(self: Arc<Self>, p: &Phone, addr: SocketAddr, t: Tls) -> Result<()> {
        let (mut r, mut w) = tokio::io::split(t);
        let hi = timeout(Duration::from_secs(8), files::message(&mut r)).await.context("the phone said nothing")??;
        if hi["t"] != "hello" {
            bail!("not a greeting")
        }
        let (tx, mut rx) = mpsc::unbounded_channel::<Frame>();
        let name =
            hi["name"].as_str().filter(|n| !n.is_empty()).unwrap_or(&p.name).chars().take(60).collect::<String>();
        let l = Arc::new(Live {
            tx: tx.clone(),
            addr,
            name: Mutex::new(name.clone()),
            may: Mutex::new(Value::Null),
            held: Default::default(),
            model: hi["model"].as_str().unwrap_or("").chars().take(60).collect(),
            awake: AtomicBool::new(false),
            since: now(),
            end: Notify::new(),
            battery: Mutex::new(Value::Null),
            notices: Mutex::new(Value::Null),
        });
        self.live.lock().unwrap().insert(p.id.clone(), l.clone());
        let _ = self.edit(|c| {
            if let Some(x) = c.phones.iter_mut().find(|x| x.id == p.id) {
                x.last = Some(addr.ip().to_string());
                x.name = name.clone()
            }
        });
        // Told once more, because something may have been switched since the greeting was sent.
        self.shared(&hi["share"]);
        let _ = tx.send(Frame::msg(json!({"t": "settings", "settings": self.told()})));
        self.poke();
        self.desk.note("here", &name);

        let heard = Arc::new(Mutex::new(Instant::now()));
        let writer = tokio::spawn(async move {
            while let Some(f) = rx.recv().await {
                frame::write(&mut w, &f).await?
            }
            anyhow::Ok(())
        });
        let mut reader = {
            let (e, l, heard, id) = (self.clone(), l.clone(), heard.clone(), p.id.clone());
            tokio::spawn(async move {
                let end = loop {
                    match frame::read(&mut r).await {
                        Ok(f) => {
                            *heard.lock().unwrap() = Instant::now();
                            match f {
                                Frame::Input(b) => match input::unpack(&b) {
                                    Ok(v) => e.steer(&v, &l),
                                    Err(x) => break x,
                                },
                                Frame::Msg(v, b) => {
                                    let e = e.clone();
                                    if v["t"] == "bye" {
                                        e.let_go(&l);
                                        e.forget(&id);
                                        break anyhow::anyhow!("unpaired on the phone");
                                    }
                                    e.hear(&id, &l, v, b)
                                }
                                Frame::Chunk(_) => break anyhow::anyhow!("a piece of a file in the wrong place"),
                            }
                        }
                        Err(x) => break x,
                    }
                };
                // Whatever the phone was holding down is let go.
                e.let_go(&l);
                end
            })
        };
        // When the phone was last asked something: one that steers without a pause is never quiet, but it has to hear
        // from here too.
        let mut asked: Option<Instant> = None;
        let mut spoke = Instant::now();
        let mut clock = std::time::SystemTime::now();
        let end = loop {
            tokio::select! {
                e = &mut reader => break e?,
                _ = l.end.notified() => break anyhow::anyhow!("closed here"),
                _ = sleep(Duration::from_secs(1)) => {
                    // A jump in the clock means this PC slept: check at once.
                    let t = std::time::SystemTime::now();
                    let slept = t.duration_since(clock).map(|d| d > Duration::from_secs(8)).unwrap_or(false);
                    clock = t;
                    let quiet = heard.lock().unwrap().elapsed();
                    let limit = if slept {
                        0
                    } else if l.awake.load(Relaxed) {
                        4
                    } else {
                        110
                    };
                    match asked {
                        Some(a) if *heard.lock().unwrap() > a => asked = None,
                        Some(a) if a.elapsed() > Duration::from_secs(if l.awake.load(Relaxed) { 5 } else { 12 }) => {
                            break anyhow::anyhow!("the phone went quiet")
                        }
                        None if quiet.as_secs() >= limit
                            || (quiet.as_secs() < 4 && spoke.elapsed().as_secs() >= 50) =>
                        {
                            let _ = l.tx.send(Frame::msg(json!({"t": "ping"})));
                            asked = Some(Instant::now());
                            spoke = Instant::now()
                        }
                        _ => {}
                    }
                }
            }
        };
        reader.abort();
        writer.abort();
        self.let_go(&l);
        {
            let mut m = self.live.lock().unwrap();
            if m.get(&p.id).is_some_and(|x| Arc::ptr_eq(x, &l)) {
                m.remove(&p.id);
            }
        }
        self.sides.lock().await.remove(&p.id);
        self.notices_left(&p.id);
        if self.live.lock().unwrap().is_empty() {
            if self.steer.lock().unwrap().take().is_some() {
                self.desk.steering(false)
            }
        }
        self.poke();
        self.desk.note("gone", &name);
        Err(end)
    }

    /// Lets go of every key and button this phone holds down here.
    fn let_go(&self, l: &Live) {
        let mut h = l.held.lock().unwrap();
        let up = h.release();
        if !up.is_empty() {
            self.desk.input(&up)
        }
    }

    fn steer(&self, v: &[input::Input], l: &Live) {
        // Looked at while nobody else can change what is held, so a key can't go down right after a pause let go of
        // all.
        {
            let mut held = l.held.lock().unwrap();
            if self.paused() || !self.settings().control {
                drop(held);
                return self.let_go(l);
            }
            for i in v {
                held.note(i)
            }
            self.desk.input(v);
        }
        if self.steer.lock().unwrap().replace(Instant::now()).is_none() {
            self.desk.steering(true);
            self.poke()
        }
    }

    fn hear(self: Arc<Self>, id: &str, l: &Arc<Live>, v: Value, blob: Vec<u8>) {
        match v["t"].as_str().unwrap_or("") {
            "pong" => {}
            "ping" => {
                let _ = l.tx.send(Frame::msg(json!({"t": "pong"})));
            }
            "awake" => {
                let on = v["on"] == true;
                l.awake.store(on, Relaxed);
                self.desk.awake(self.all().iter().any(|l| l.awake.load(Relaxed)));
                if on {
                    for (t, x) in [("front", &self.front), ("media", &self.media)] {
                        let x = x.lock().unwrap().clone();
                        if !x.is_null() {
                            let mut x = x;
                            x["t"] = json!(t);
                            let _ = l.tx.send(Frame::msg(x));
                        }
                    }
                }
                self.poke()
            }
            "battery" => {
                *l.battery.lock().unwrap() = json!({"level": v["level"].as_i64(), "charging": v["charging"] == true});
                self.poke()
            }
            // Sent on greeting and whenever one of them changes, so the window never shows an old one.
            "facts" => {
                let name =
                    v["name"].as_str().unwrap_or("").chars().filter(|c| !c.is_control()).take(60).collect::<String>();
                if !name.is_empty() && *l.name.lock().unwrap() != name {
                    *l.name.lock().unwrap() = name.clone();
                    let _ = self.edit(|c| {
                        if let Some(x) = c.phones.iter_mut().find(|x| x.id == id) {
                            x.name = name
                        }
                    });
                }
                *l.may.lock().unwrap() = v["may"].clone();
                *l.notices.lock().unwrap() = v["notices"].clone();
                if v["notices"] == false || v["may"]["notices"] == "no" {
                    self.notices_wipe(Some(id))
                }
                self.poke()
            }
            // Photos or a folder on the phone changed while this PC was looking at them.
            "fresh" => self.tell(json!({"t": "fresh", "what": v["what"], "path": v["path"]})),
            "notice" | "notice-gone" | "notice-all" => self.notice(id, &v),
            // It rang for long enough, or someone found it.
            "ringing" => self.tell(json!({"t": "ringing", "on": v["on"] == true})),
            "share" => self.shared(&v["share"]),
            // What someone sends with a tap comes through even while copies don't come by themselves.
            "clip" => {
                if (self.settings().clip_in || v["asked"] == true) && !self.paused() {
                    let c = match v["kind"].as_str() {
                        Some("text") => Clip::Text(v["text"].as_str().unwrap_or("").to_string()),
                        Some("image") if blob.len() < frame::MAX => Clip::Image(blob),
                        _ => return,
                    };
                    *self.last_clip.lock().unwrap() = (clip_hash(&c), None);
                    self.keep_clip(true, c.clone());
                    self.rt.clone().spawn_blocking(move || {
                        if let Err(e) = self.desk.set_clip(&c) {
                            self.tell(json!({"t": "toast", "text": format!("Couldn't use the copied text: {e}")}))
                        } else {
                            self.tell(json!({"t": "clipped", "from": "phone"}));
                            self.desk.note("clip", "")
                        }
                    });
                }
            }
            "open" => {
                if self.settings().links && !self.paused() {
                    let u = v["url"].as_str().unwrap_or("").to_string();
                    if web(&u) {
                        self.rt.clone().spawn_blocking(move || {
                            let _ = self.desk.open(&u);
                        });
                    }
                }
            }
            "dial" => {
                let (id, n, to) = (id.to_string(), v["id"].clone(), l.addr);
                self.rt.clone().spawn(async move {
                    if let Err(e) = self.clone().answer(&id, to, n).await {
                        self.tell(json!({"t": "log", "text": format!("{e:#}")}))
                    }
                });
            }
            // Questions may come over the main link too; long ones use their own.
            _ => {
                let (tx, id) = (l.tx.clone(), id.to_string());
                self.rt.clone().spawn_blocking(move || {
                    let _ = tx.send(self.serve(&id, v));
                });
            }
        }
    }

    fn keep_clip(&self, from_phone: bool, c: Clip) {
        let mut h = self.clips.lock().unwrap();
        h.retain(|x| x.2 != c);
        h.push_front((now(), from_phone, c));
        h.truncate(30);
        let mut n = 0;
        h.retain(|x| {
            if let Clip::Image(b) = &x.2 {
                n += b.len();
                n == b.len() || n <= 80 << 20
            } else {
                true
            }
        });
        drop(h);
        self.poke()
    }

    /// Things that happened on this PC.
    pub fn event(self: &Arc<Self>, e: Event) {
        match e {
            Event::Clip(c) => {
                // What stays here now is forgotten at once. Nothing is kept for later, so switching on can't let old
                // copies out.
                let s = self.settings();
                if !s.clip_out || self.paused() || (!s.clip_pictures && matches!(c, Clip::Image(_))) {
                    *self.last_clip.lock().unwrap() = ([0; 32], None);
                    return;
                }
                // What came from the phone doesn't go back. Some apps also report one copy twice.
                let h = clip_hash(&c);
                {
                    let mut l = self.last_clip.lock().unwrap();
                    if l.0 == h && l.1.is_none_or(|t| t.elapsed() < Duration::from_secs(2)) {
                        return;
                    }
                    *l = (h, Some(Instant::now()))
                }
                self.send_clip(&c, false);
                self.keep_clip(false, c)
            }
            Event::Front(v) => {
                *self.front.lock().unwrap() = v.clone();
                let mut v = v;
                v["t"] = json!("front");
                self.say(true, v)
            }
            Event::Media(v) => {
                *self.media.lock().unwrap() = v.clone();
                let mut v = v;
                v["t"] = json!("media");
                self.say(true, v)
            }
            Event::Send(p) => {
                let _ = self.send_files(p, None, None);
            }
            Event::StopKey => {
                if self.settings().stop_key {
                    self.pause(!self.paused())
                }
            }
            Event::Notice(v) => self.notice_told(v),
            Event::CamWindow(v) => self.tell(v),
            Event::CamPhones(v) => {
                if self.settings().webcam {
                    self.say(false, v)
                }
            }
            Event::Woke => {
                for l in self.all() {
                    let _ = l.tx.send(Frame::msg(json!({"t": "ping"})));
                }
                self.woke.notify_waiters()
            }
        }
    }

    /// `asked`: someone pressed a button for just this one, so the phone takes it even while copies stay here.
    fn send_clip(&self, c: &Clip, asked: bool) {
        let mut f = match c {
            Clip::Text(t) if t.len() <= 1 << 20 => Frame::msg(json!({"t": "clip", "kind": "text", "text": t})),
            Clip::Text(_) => {
                return self.tell(json!({
                    "t": "toast",
                    "text": "That text is too long for the clipboard on the phone. Send it as a file instead."
                }))
            }
            Clip::Image(b) if b.len() > LARGE => {
                // More than one piece on the link can hold. As a photo it is a tenth of that, and nobody sees the
                // difference.
                let (b, to, ui) = (b.clone(), self.all(), self.ui.clone());
                self.rt.spawn_blocking(move || match photo(&b) {
                    Some(b) => {
                        let f = Frame::Msg(json!({
                            "t": "clip",
                            "kind": "image",
                            "mime": "image/jpeg",
                            "asked": asked
                        }), b);
                        for l in to {
                            let _ = l.tx.send(f.clone());
                        }
                    }
                    None => {
                        let _ = ui.send(json!({
                            "t": "toast",
                            "text": "That picture is too large for the clipboard on the phone. Send it as a file instead."
                        }));
                    }
                });
                return;
            }
            Clip::Image(b) => Frame::Msg(json!({"t": "clip", "kind": "image", "mime": "image/png"}), b.clone()),
            Clip::Files(f) => {
                let id = hex(&random::<8>());
                let list: Vec<Value> = f
                    .iter()
                    .take(50)
                    .map(|p| {
                        json!({
                            "n": p.file_name().map(|n| n.to_string_lossy()),
                            "s": std::fs::metadata(p).map(|m| m.len()).unwrap_or(0),
                            "d": p.is_dir()
                        })
                    })
                    .collect();
                let mut o = self.offers.lock().unwrap();
                o.push_front((id.clone(), f.clone()));
                o.truncate(20);
                Frame::msg(json!({"t": "clip", "kind": "files", "offer": id, "count": f.len(), "files": list}))
            }
        };
        if let (true, Frame::Msg(v, _)) = (asked, &mut f) {
            v["asked"] = json!(true)
        }
        for l in self.all() {
            let _ = l.tx.send(f.clone());
        }
    }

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

    fn serve(&self, id: &str, v: Value) -> Frame {
        let q = v["q"].clone();
        match self.respond(id, &v) {
            Ok((mut a, b)) => {
                if v["t"] == "grab" {
                    self.give(id, &a)
                }
                if !a.is_object() {
                    a = json!({"v": a})
                }
                a["t"] = json!("re");
                a["q"] = q;
                a["ok"] = json!(true);
                Frame::Msg(a, b)
            }
            Err(e) => Frame::msg(json!({"t": "re", "q": q, "ok": false, "err": format!("{e:#}")})),
        }
    }

    fn give(&self, id: &str, got: &Value) {
        let mut g = self.given.lock().unwrap();
        for p in got["items"].as_array().into_iter().flatten().filter_map(|i| i["path"].as_str()) {
            let x = (id.to_string(), PathBuf::from(p));
            if !g.contains(&x) {
                g.push_front(x)
            }
        }
        g.truncate(5000)
    }

    /// The markers are up while any phone aims. One that was silent for a while gets them back as soon as it asks
    /// again.
    fn aim(&self, id: &str, on: bool, keep: bool) -> Result<Value> {
        let show = {
            let mut a = self.aiming.lock().unwrap();
            let up = a.values().any(|x| x.1);
            if keep {
                if let Some(x) = a.get_mut(id) {
                    *x = (Instant::now(), true)
                }
            } else if on {
                a.insert(id.into(), (Instant::now(), true));
            } else {
                a.remove(id);
            }
            let now = a.values().any(|x| x.1);
            (now != up).then_some(now)
        };
        if keep {
            if show == Some(true) {
                self.desk.aim(true)?;
            }
            return Ok(json!({"windows": self.desk.windows()?}));
        }
        if on || show.is_some() {
            self.desk.aim(on)
        } else {
            Ok(json!({}))
        }
    }

    fn respond(&self, id: &str, v: &Value) -> Result<(Value, Vec<u8>)> {
        let s = self.settings();
        let what = v["t"].as_str().unwrap_or("");
        if self.paused() {
            bail!("Paused on the PC")
        }
        let need = |ok: bool, w: &str| if ok { Ok(()) } else { Err(anyhow::anyhow!("{w} is switched off on the PC")) };
        let path = || v["path"].as_str().filter(|p| !p.is_empty()).map(PathBuf::from).context("no path");
        match what {
            "places" | "ls" | "stamp" | "thumb" | "search" => need(s.browse, "Browsing")?,
            "mkdir" | "rename" | "trash" => {
                need(s.browse, "Browsing")?;
                need(s.change, "Changing files")?
            }
            "shot" => need(s.shots, "Seeing the screen")?,
            "aim" | "windows" | "grab" | "near" => need(s.grab, "Grabbing")?,
            "read" => {
                need(s.grab, "Grabbing")?;
                need(s.shots, "Seeing the screen")?
            }
            "act" => need(s.control, "Control")?,
            "openfile" => {
                need(s.browse, "Browsing")?;
                need(s.control, "Control")?
            }
            _ => {}
        }
        Ok(match what {
            "places" => (json!({"places": self.desk.places(), "inbox": self.inbox()}), vec![]),
            "ls" => {
                let p = path()?;
                (json!({"path": p, "items": files::list(&p, s.hidden)?, "up": p.parent()}), vec![])
            }
            // When this folder last changed: a cheap question the phone repeats while it shows the folder.
            "stamp" => {
                let m = std::fs::metadata(path()?)?;
                (json!({"at": m.modified().map(files::millis).unwrap_or(0)}), vec![])
            }
            "thumb" => {
                let (p, n) = (path()?, v["size"].as_u64().unwrap_or(256).clamp(32, 2048) as u32);
                let b = match self.desk.icon(&p, n) {
                    Ok(b) => b,
                    Err(_) => thumb(&p, n)?,
                };
                (json!({}), b)
            }
            "search" => (json!({"items": self.search(v["text"].as_str().unwrap_or(""), v["path"].as_str())}), vec![]),
            "mkdir" => {
                let p = path()?.join(files::clean(v["name"].as_str().unwrap_or("New folder")));
                std::fs::create_dir(&p)?;
                (json!({"path": p}), vec![])
            }
            "rename" => {
                let p = path()?;
                let to = p.with_file_name(files::clean(v["name"].as_str().context("no name")?));
                if to.exists() && to.to_string_lossy().to_lowercase() != p.to_string_lossy().to_lowercase() {
                    bail!("There's already something with that name")
                }
                std::fs::rename(&p, &to)?;
                (json!({"path": to}), vec![])
            }
            "trash" => {
                let p = path()?;
                if p.parent().is_none() {
                    bail!("Not a whole drive")
                }
                self.desk.trash(&p)?;
                (json!({}), vec![])
            }
            "openfile" => {
                self.desk.open(&path()?.to_string_lossy())?;
                (json!({}), vec![])
            }
            "shot" => self.desk.shot(v)?,
            "aim" => (self.aim(id, v["on"] == true, v["keep"] == true)?, vec![]),
            "windows" => (json!({"windows": self.desk.windows()?}), vec![]),
            "grab" => (self.desk.grab(v)?, vec![]),
            "near" => (self.desk.near(v)?, vec![]),
            // Goes to the phone that asked and nowhere else: not kept, not logged.
            "read" => (self.desk.read(v)?, vec![]),
            "act" => (self.desk.act(v)?, vec![]),
            _ => bail!("This PC doesn't know \"{what}\" yet"),
        })
    }

    fn search(&self, text: &str, under: Option<&str>) -> Vec<Value> {
        let words: Vec<String> = text.to_lowercase().split_whitespace().map(String::from).collect();
        if words.is_empty() {
            return vec![];
        }
        let mut todo: VecDeque<PathBuf> = match under {
            Some(p) => [PathBuf::from(p)].into(),
            None => self
                .desk
                .places()
                .iter()
                .filter(|p| p["kind"] != "drive")
                .filter_map(|p| p["path"].as_str().map(PathBuf::from))
                .collect(),
        };
        let end = Instant::now() + Duration::from_secs(3);
        let mut out = vec![];
        let mut seen = std::collections::HashSet::new();
        while let Some(d) = todo.pop_front() {
            if out.len() >= 200 || Instant::now() > end {
                break;
            }
            if !seen.insert(d.clone()) {
                continue;
            }
            for e in std::fs::read_dir(&d).into_iter().flatten().flatten() {
                let n = e.file_name().to_string_lossy().into_owned();
                let Ok(m) = e.metadata() else { continue };
                if n.starts_with('.') || n.ends_with(files::PART) || m.file_type().is_symlink() {
                    continue;
                }
                let l = n.to_lowercase();
                if words.iter().all(|w| l.contains(w.as_str())) {
                    out.push(json!({
                        "n": n,
                        "d": m.is_dir(),
                        "s": m.len(),
                        "m": m.modified().map(files::millis).unwrap_or(0),
                        "p": e.path()
                    }))
                }
                if m.is_dir() && !matches!(l.as_str(), "node_modules" | "target" | "$recycle.bin" | "appdata") {
                    todo.push_back(e.path())
                }
            }
        }
        out
    }

    /// The phone wants another line: for questions, or to move files.
    async fn answer(self: Arc<Self>, id: &str, to: SocketAddr, n: Value) -> Result<()> {
        let (mut t, _) = self.call(to, Some(id), json!({"kind": "open", "id": n})).await?;
        let op = timeout(Duration::from_secs(15), files::message(&mut t)).await.context("nothing asked")??;
        match op["op"].as_str().unwrap_or("") {
            "side" => {
                let (mut r, mut w) = tokio::io::split(t);
                let (tx, mut rx) = mpsc::unbounded_channel::<Frame>();
                tokio::spawn(async move {
                    while let Some(f) = rx.recv().await {
                        if frame::write(&mut w, &f).await.is_err() {
                            break;
                        }
                    }
                });
                while let Ok(Frame::Msg(v, _)) = frame::read(&mut r).await {
                    if self.phone(id).is_none() {
                        break;
                    }
                    let (e, tx, id) = (self.clone(), tx.clone(), id.to_string());
                    self.rt.spawn_blocking(move || {
                        let _ = tx.send(e.serve(&id, v));
                    });
                }
                Ok(())
            }
            "cam" => {
                let cam = match self.desk.cam() {
                    Some(_) if self.paused() => return refuse(&mut t, "Paused on the PC").await,
                    Some(_) if !self.settings().webcam => {
                        return refuse(&mut t, "The webcam is switched off on the PC").await
                    }
                    Some(cam) => cam,
                    None => return refuse(&mut t, "This PC can't be a webcam").await,
                };
                let name = self.phone(id).map(|p| p.name).unwrap_or_default();
                self.poke();
                let end = cam::serve(t, cam, &name, &op).await;
                self.poke();
                end
            }
            "put" => {
                let s = self.settings();
                if self.paused() {
                    return refuse(&mut t, "Paused on the PC").await;
                }
                let aim = match (&op["at"], op["dir"].as_str()) {
                    (at, _) if at.is_object() && s.grab => {
                        let (e, at) = (self.clone(), at.clone());
                        tokio::task::spawn_blocking(move || e.desk.folder_at(&at)).await?
                    }
                    (_, Some(d)) if s.browse && s.change => Some(PathBuf::from(d)),
                    _ => None,
                };
                let to = {
                    let e = self.clone();
                    tokio::task::spawn_blocking(move || e.route(aim)).await?
                };
                let mid = format!(
                    "p{}",
                    op["batch"]
                        .as_str()
                        .unwrap_or("")
                        .chars()
                        .filter(|c| c.is_ascii_alphanumeric())
                        .take(40)
                        .collect::<String>()
                );
                // A second try of the same batch goes on where the first one stopped.
                let m = {
                    let mut ms = self.moves.lock().unwrap();
                    match ms.iter().find(|m| m.id == mid && m.phone == id).cloned() {
                        Some(m) => m,
                        None => {
                            let m = Move::new(mid, false, id, op["title"].as_str().unwrap_or("Files"), vec![]);
                            ms.push_front(m.clone());
                            trim(&mut ms);
                            m
                        }
                    }
                };
                if m.p.stop.load(Relaxed) {
                    return refuse(&mut t, "Stopped on the PC").await;
                }
                let no = m.no.lock().unwrap().clone();
                if !no.is_empty() {
                    return refuse(&mut t, &no).await;
                }
                *m.state.lock().unwrap() = "go";
                self.poke();
                let mut memo = m.memo.lock().await;
                let r = files::receive(&mut t, &to, &m.p, &mut memo).await;
                drop(memo);
                // A full or locked drive stays that way, so the phone hears it instead of trying for an hour.
                let no = r
                    .as_ref()
                    .err()
                    .filter(|e| !files::link_broke(e) && !e.to_string().ends_with(files::DAMAGED))
                    .map(|e| if m.p.stop.load(Relaxed) { "Stopped on the PC".into() } else { said(e) });
                if let Some(no) = &no {
                    *m.no.lock().unwrap() = no.clone()
                }
                let r = self.finish(&m, r, &op);
                if let Some(no) = no {
                    let _ = refuse(&mut t, &no).await;
                }
                r
            }
            "get" => {
                let s = self.settings();
                if self.paused() {
                    return refuse(&mut t, "Switched off on the PC").await;
                }
                let paths: Vec<PathBuf> = match op["offer"].as_str() {
                    Some(o) => {
                        self.offers.lock().unwrap().iter().find(|x| x.0 == o).map(|x| x.1.clone()).unwrap_or_default()
                    }
                    None => op["paths"]
                        .as_array()
                        .into_iter()
                        .flatten()
                        .filter_map(|p| p.as_str())
                        .map(PathBuf::from)
                        .collect(),
                };
                if op["offer"].is_null() && !s.browse {
                    let ok = s.grab && {
                        let g = self.given.lock().unwrap();
                        paths.iter().all(|p| g.iter().any(|(i, x)| i == id && x == p))
                    };
                    if !ok {
                        return refuse(&mut t, "Switched off on the PC").await;
                    }
                }
                let items = match tokio::task::spawn_blocking(move || files::gather(&paths)).await? {
                    Ok(i) if !i.is_empty() => i,
                    Ok(_) => return refuse(&mut t, "Those files are no longer there").await,
                    Err(e) => return refuse(&mut t, &format!("{e:#}")).await,
                };
                let mid = format!("g{}", op["batch"].as_str().unwrap_or("").chars().take(40).collect::<String>());
                let m = {
                    let mut ms = self.moves.lock().unwrap();
                    match ms.iter().find(|m| m.id == mid).cloned() {
                        Some(m) => m,
                        None => {
                            let m = Move::new(mid, true, id, &title(&items), vec![]);
                            ms.push_front(m.clone());
                            trim(&mut ms);
                            m
                        }
                    }
                };
                *m.state.lock().unwrap() = "go";
                self.poke();
                let r = files::send(&mut t, &items, &m.p).await;
                if let Err(e) = &r {
                    if !files::link_broke(e) {
                        let _ = refuse(&mut t, &format!("{e:#}")).await;
                    }
                }
                self.finish(&m, r.map(|_| vec![]), &op)
            }
            _ => bail!("the phone asked for something unknown"),
        }
    }

    fn finish(&self, m: &Arc<Move>, r: Result<Vec<PathBuf>>, hint: &Value) -> Result<()> {
        let out = match r {
            Ok(g) => {
                *m.state.lock().unwrap() = "done";
                *m.got.lock().unwrap() = g.clone();
                if !m.out && !g.is_empty() {
                    let mut h = hint.clone();
                    let n = m.p.note.lock().unwrap();
                    if !n.is_empty() {
                        if !h.is_object() {
                            h = json!({})
                        }
                        h["note"] = json!(*n)
                    }
                    drop(n);
                    self.desk.landed(&g, &h);
                    self.tell(json!({"t": "landed", "id": m.id, "count": g.len()}))
                }
                Ok(())
            }
            Err(e) => {
                let stop = m.p.stop.load(Relaxed);
                *m.state.lock().unwrap() = if stop {
                    "stopped"
                } else if files::link_broke(&e) {
                    "wait"
                } else {
                    "failed"
                };
                *m.err.lock().unwrap() = if stop { String::new() } else { format!("{e:#}") };
                if stop {
                    Ok(())
                } else {
                    Err(e)
                }
            }
        };
        // Half a file is only worth keeping while somebody still wants to finish it.
        if !m.out && matches!(*m.state.lock().unwrap(), "stopped" | "failed") {
            if let Ok(mut h) = m.memo.try_lock() {
                h.sweep()
            }
        }
        self.tell(json!({"t": "moves", "moves": self.moves_json()}));
        self.poke();
        out
    }

    // ---- things this PC asks the phone ----

    async fn side(self: &Arc<Self>, id: &str) -> Result<Arc<Side>> {
        let mut m = self.sides.lock().await;
        if let Some(s) = m.get(id) {
            if !s.tx.is_closed() {
                return Ok(s.clone());
            }
        }
        let to = self.live.lock().unwrap().get(id).map(|l| l.addr).context("The phone isn't connected")?;
        let (t, _) = self.call(to, Some(id), json!({"kind": "side"})).await?;
        let (mut r, mut w) = tokio::io::split(t);
        let (tx, mut rx) = mpsc::unbounded_channel::<Frame>();
        let s = Arc::new(Side { tx, wait: Default::default() });
        m.insert(id.into(), s.clone());
        let weak = Arc::downgrade(&s);
        tokio::spawn(async move {
            while let Some(f) = rx.recv().await {
                if frame::write(&mut w, &f).await.is_err() {
                    break;
                }
            }
        });
        tokio::spawn(async move {
            while let Ok(Frame::Msg(v, b)) = frame::read(&mut r).await {
                let Some(s) = weak.upgrade() else { break };
                if let Some(a) = v["q"].as_u64().and_then(|q| s.wait.lock().unwrap().remove(&q)) {
                    let _ = a.send((v, b));
                }
            }
            if let Some(s) = weak.upgrade() {
                s.wait.lock().unwrap().clear()
            }
        });
        Ok(s)
    }

    pub async fn ask(self: &Arc<Self>, id: &str, mut v: Value) -> Result<(Value, Vec<u8>)> {
        for again in [true, false] {
            let s = self.side(id).await?;
            let q = self.next.fetch_add(1, Relaxed);
            v["q"] = json!(q);
            let (a, b) = oneshot::channel();
            s.wait.lock().unwrap().insert(q, a);
            if s.tx.send(Frame::msg(v.clone())).is_ok() {
                match timeout(Duration::from_secs(20), b).await {
                    Ok(Ok((v, b))) => {
                        if v["ok"] == true {
                            return Ok((v, b));
                        }
                        bail!("{}", v["err"].as_str().unwrap_or("The phone said no"))
                    }
                    Err(_) => {
                        s.wait.lock().unwrap().remove(&q);
                        bail!("The phone took too long")
                    }
                    Ok(Err(_)) => {}
                }
            }
            self.sides.lock().await.remove(id);
            if !again {
                break;
            }
        }
        bail!("The link to the phone broke")
    }

    fn pick(&self, id: Option<&str>) -> Result<String> {
        if let Some(i) = id.filter(|i| !i.is_empty()) {
            return Ok(i.into());
        }
        self.live
            .lock()
            .unwrap()
            .keys()
            .next()
            .cloned()
            .or_else(|| self.cfg.lock().unwrap().phones.first().map(|p| p.id.clone()))
            .context("Pair a phone first")
    }

    /// Sends files to the phone, into the folder `into` there when one is named. Without a link it waits for one; a
    /// broken link is picked up where it stopped.
    pub fn send_files(self: &Arc<Self>, paths: Vec<PathBuf>, to: Option<&str>, into: Option<String>) -> Result<String> {
        let id = self.pick(to)?;
        let paths: Vec<PathBuf> = paths.into_iter().filter(|p| p.exists()).collect();
        if paths.is_empty() {
            bail!("Nothing to send")
        }
        let name = paths[0].file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
        let t = if paths.len() == 1 { name } else { format!("{name} and {} more", paths.len() - 1) };
        let m = Move::new(hex(&random::<8>()), true, &id, &t, paths);
        *m.into.lock().unwrap() = into;
        {
            let mut ms = self.moves.lock().unwrap();
            ms.push_front(m.clone());
            trim(&mut ms)
        }
        self.poke();
        let (e, mid) = (self.clone(), m.id.clone());
        self.rt.spawn(async move {
            let end = Instant::now() + Duration::from_secs(3600);
            let items = {
                let p = m.paths.clone();
                match tokio::task::spawn_blocking(move || files::gather(&p)).await {
                    Ok(Ok(i)) => i,
                    Ok(Err(x)) => {
                        let _ = e.finish(&m, Err(x), &Value::Null);
                        return;
                    }
                    Err(_) => return,
                }
            };
            loop {
                let to = e.live.lock().unwrap().get(&id).map(|l| l.addr);
                if let Some(to) = to {
                    let _turn = e.turns.acquire().await;
                    if m.p.stop.load(Relaxed) {
                        *m.state.lock().unwrap() = "stopped";
                        e.poke();
                        return;
                    }
                    *m.state.lock().unwrap() = "go";
                    let r = async {
                        let (mut t, _) = e
                            .call(to, Some(&id), {
                                let mut o = json!({"kind": "put", "batch": m.id, "title": *m.title.lock().unwrap()});
                                if let Some(d) = &*m.into.lock().unwrap() {
                                    o["to"] = json!(d)
                                }
                                o
                            })
                            .await?;
                        files::send(&mut t, &items, &m.p).await
                    }
                    .await;
                    let _ = e.finish(&m, r.map(|_| vec![]), &Value::Null);
                }
                if *m.state.lock().unwrap() != "wait" && to.is_some() {
                    return;
                }
                if m.p.stop.load(Relaxed) {
                    *m.state.lock().unwrap() = "stopped";
                    e.poke();
                    return;
                }
                if Instant::now() > end {
                    *m.state.lock().unwrap() = "failed";
                    *m.err.lock().unwrap() = "The phone didn't come back".into();
                    e.poke();
                    return;
                }
                sleep(Duration::from_millis(700)).await
            }
        });
        Ok(mid)
    }

    /// Takes files from the phone into a folder here.
    async fn fetch(self: Arc<Self>, id: String, what: Value, t: String, dir: Option<PathBuf>) -> Result<Vec<PathBuf>> {
        let m = Move::new(hex(&random::<8>()), false, &id, &t, vec![]);
        *m.what.lock().unwrap() = Some((what.clone(), dir.clone()));
        {
            let mut ms = self.moves.lock().unwrap();
            ms.push_front(m.clone());
            trim(&mut ms)
        }
        self.poke();
        let end = Instant::now() + Duration::from_secs(3600);
        loop {
            let to = self.live.lock().unwrap().get(&id).map(|l| l.addr);
            if let Some(to) = to {
                let _turn = self.turns.acquire().await;
                if m.p.stop.load(Relaxed) {
                    *m.state.lock().unwrap() = "stopped";
                    self.poke();
                    bail!("stopped")
                }
                *m.state.lock().unwrap() = "go";
                let into = {
                    let (e, d) = (self.clone(), dir.clone());
                    tokio::task::spawn_blocking(move || e.route(d)).await?
                };
                let mut memo = m.memo.lock().await;
                let r = async {
                    let (mut t, _) =
                        self.call(to, Some(&id), json!({"kind": "get", "items": what, "batch": m.id})).await?;
                    files::receive(&mut t, &into, &m.p, &mut memo).await
                }
                .await;
                self.finish(&m, r, &Value::Null).ok();
                if *m.state.lock().unwrap() == "done" {
                    return Ok(m.got.lock().unwrap().clone());
                }
                if *m.state.lock().unwrap() != "wait" {
                    bail!("{}", m.err.lock().unwrap())
                }
            }
            if m.p.stop.load(Relaxed) || Instant::now() > end {
                *m.state.lock().unwrap() = "stopped";
                self.poke();
                bail!("stopped")
            }
            sleep(Duration::from_millis(700)).await
        }
    }

    // ---- pairing ----

    pub fn pair_start(self: &Arc<Self>) {
        let run = self.next.fetch_add(1, Relaxed);
        let fresh = {
            let mut p = self.pairing.lock().unwrap();
            if p.is_some() {
                false
            } else {
                *p = Some(Pairing {
                    run,
                    offer: Offer::new(self.me.print(), &self.desk.name()),
                    asking: None,
                    answer: None,
                });
                true
            }
        };
        if fresh {
            let e = self.clone();
            self.rt.spawn(async move {
                let mut round = 0u32;
                loop {
                    let Some(o) = e.pairing.lock().unwrap().as_ref().filter(|p| p.run == run).map(|p| p.offer.clone())
                    else {
                        return;
                    };
                    let mut to: Vec<SocketAddr> = if round % 2 == 0 {
                        e.cfg.lock().unwrap().addrs.iter().filter_map(|a| a.parse().ok()).collect()
                    } else {
                        vec![]
                    };
                    if let Some(a) = e.reach(&o.find_key(), None, round % 4 == 1, Duration::from_millis(500)).await {
                        to.insert(0, a)
                    }
                    for a in to {
                        match e.clone().meet(&o, a).await {
                            Ok(true) => {
                                *e.pairing.lock().unwrap() = None;
                                e.poke();
                                return;
                            }
                            Ok(false) => {}
                            Err(x) => e.tell(json!({"t": "log", "text": format!("pairing {a}: {x:#}")})),
                        }
                    }
                    round += 1;
                    sleep(Duration::from_millis(250)).await
                }
            });
        }
        self.poke()
    }

    pub fn pair_stop(&self) {
        *self.pairing.lock().unwrap() = None;
        self.poke()
    }

    pub fn pair_answer(&self, yes: bool) {
        if let Some(a) = self.pairing.lock().unwrap().as_mut().and_then(|p| p.answer.take()) {
            let _ = a.send(yes);
        }
    }

    async fn meet(self: Arc<Self>, o: &Offer, a: SocketAddr) -> Result<bool> {
        let (mut t, who) = self.call(a, None, json!({"kind": "pair"})).await?;
        let v = timeout(Duration::from_secs(10), files::message(&mut t)).await.context("the phone said nothing")??;
        let print: Vec<u8> = (0..32).map(|i| u8::from_str_radix(&who[i * 2..i * 2 + 2], 16).unwrap()).collect();
        if v["t"] != "pair" || !o.check(&print, &unb64(v["proof"].as_str().unwrap_or(""))?) {
            let _ = frame::write(
                &mut t,
                &Frame::msg(json!({
                    "t": "pair",
                    "ok": false,
                    "err": "That code is no longer good. Scan the new one."
                })),
            )
            .await;
            bail!("wrong code")
        }
        let find = unb64(v["find"].as_str().unwrap_or(""))?;
        if find.len() != 32 {
            bail!("no key")
        }
        let short =
            |k: &str| v[k].as_str().unwrap_or("").chars().filter(|c| !c.is_control()).take(60).collect::<String>();
        let (name, model) = (short("name"), short("model"));
        let rx = {
            let mut p = self.pairing.lock().unwrap();
            let Some(p) = p.as_mut().filter(|p| p.offer.secret == o.secret && p.asking.is_none()) else {
                bail!("too late")
            };
            let (tx, rx) = oneshot::channel();
            p.asking = Some((name.clone(), model.clone()));
            p.answer = Some(tx);
            rx
        };
        self.poke();
        self.tell(json!({"t": "asking", "name": name}));
        self.desk.note("asking", &name);
        // The person at the PC says yes. The phone hanging up counts as no.
        let yes = {
            let mut b = [0u8; 1];
            tokio::select! {
                a = rx => a.unwrap_or(false),
                _ = sleep(Duration::from_secs(90)) => false,
                _ = tokio::io::AsyncReadExt::read(&mut t, &mut b) => false,
            }
        };
        // Used once, whatever the answer was.
        if let Some(p) = self.pairing.lock().unwrap().as_mut() {
            *p = Pairing {
                run: p.run,
                offer: Offer::new(self.me.print(), &self.desk.name()),
                asking: None,
                answer: None,
            }
        }
        self.poke();
        if !yes {
            let _ =
                frame::write(&mut t, &Frame::msg(json!({"t": "pair", "ok": false, "err": "The PC said no."}))).await;
            return Ok(false);
        }
        let p = Phone { id: who.clone(), name, model, find: b64(&find), last: Some(a.ip().to_string()), since: now() };
        let known = self.phone(&who).is_some();
        self.edit(|c| {
            c.phones.retain(|x| x.id != p.id);
            c.phones.push(p)
        })?;
        frame::write(&mut t, &Frame::msg(json!({"t": "pair", "ok": true, "name": self.desk.name()}))).await?;
        let _ = timeout(Duration::from_secs(3), files::message(&mut t)).await;
        if known {
            self.woke.notify_waiters()
        } else {
            self.rt.spawn(self.clone().tend(who));
        }
        Ok(true)
    }

    // ---- the window ----

    fn moves_json(&self) -> Value {
        Value::Array(
            self.moves
                .lock()
                .unwrap()
                .iter()
                .map(|m| {
                    let (d, t) = (m.p.done.load(Relaxed), m.p.total.load(Relaxed));
                    let mut r = m.rate.lock().unwrap();
                    let dt = r.0.elapsed().as_secs_f64();
                    if dt > 0.4 {
                        let v = d.saturating_sub(r.1) as f64 / dt;
                        r.2 = if r.2 == 0.0 { v } else { r.2 * 0.6 + v * 0.4 };
                        r.0 = Instant::now();
                        r.1 = d
                    }
                    json!({
                        "id": m.id,
                        "out": m.out,
                        "title": *m.title.lock().unwrap(),
                        "state": *m.state.lock().unwrap(),
                        "err": *m.err.lock().unwrap(),
                        "done": d,
                        "total": t,
                        "files": m.p.files.load(Relaxed),
                        "file": *m.p.file.lock().unwrap(),
                        "rate": r.2 as u64,
                        "at": m.at,
                        "again": m.again(),
                        "note": *m.p.note.lock().unwrap(),
                        "got": m.got.lock().unwrap().iter().take(20).collect::<Vec<_>>()
                    })
                })
                .collect(),
        )
    }

    pub fn state(&self) -> Value {
        let c = self.cfg.lock().unwrap().clone();
        let live = self.live.lock().unwrap();
        let phones: Vec<Value> = c
            .phones
            .iter()
            .map(|p| {
                let l = live.get(&p.id);
                json!({
                    "id": p.id,
                    "name": l.map(|l| l.name.lock().unwrap().clone()).unwrap_or(p.name.clone()),
                    "model": l.map(|l| l.model.clone()).unwrap_or(p.model.clone()),
                    "on": l.is_some(),
                    "awake": l.is_some_and(|l| l.awake.load(Relaxed)),
                    "since": l.map(|l| l.since),
                    "addr": l.map(|l| l.addr.to_string()),
                    "battery": l.map(|l| l.battery.lock().unwrap().clone()),
                    "may": l.map(|l| l.may.lock().unwrap().clone()),
                    "notices": l.map(|l| l.notices.lock().unwrap().clone())
                })
            })
            .collect();
        drop(live);
        let pairing = self.pairing.lock().unwrap().as_ref().map(|p| {
            let (n, d) = pair::picture(&p.offer.link()).unwrap_or((0, vec![]));
            json!({
                "link": p.offer.link(),
                "size": n,
                "dots": d.iter().map(|x| if *x { '1' } else { '0' }).collect::<String>(),
                "left": pair::LIFE.saturating_sub(p.offer.born.elapsed()).as_secs(),
                "asking": p.asking.as_ref().map(|a| json!({"name": a.0, "model": a.1}))
            })
        });
        let clips: Vec<Value> = self
            .clips
            .lock()
            .unwrap()
            .iter()
            .map(|(at, from, c)| match c {
                Clip::Text(t) => json!({
                    "at": at,
                    "phone": from,
                    "kind": "text",
                    "text": t.chars().take(400).collect::<String>(),
                    "len": t.chars().count()
                }),
                Clip::Image(b) => json!({"at": at, "phone": from, "kind": "image", "size": b.len()}),
                Clip::Files(f) => json!({
                    "at": at,
                    "phone": from,
                    "kind": "files",
                    "text": f
                        .iter()
                        .take(3)
                        .filter_map(|p| p.file_name())
                        .map(|n| n.to_string_lossy())
                        .collect::<Vec<_>>()
                        .join(", "),
                    "len": f.len()
                }),
            })
            .collect();
        json!({
            "name": self.desk.name(),
            "version": env!("CARGO_PKG_VERSION"),
            "phones": phones,
            "pairing": pairing,
            "paused": self.paused(),
            "steering": self.steer.lock().unwrap().is_some(),
            "settings": c.settings,
            "inbox": self.inbox(),
            "album": self.album(),
            "usual": self.usual(),
            "addrs": c.addrs,
            "moves": self.moves_json(),
            "clips": clips,
            "notices": self.notices.count(),
            "cam": self.desk.cam().map(|c| c.state())
        })
    }

    /// Everything the window can ask for.
    pub async fn ui(self: &Arc<Self>, v: Value) -> Result<Value> {
        let s = |k: &str| v[k].as_str().unwrap_or("").to_string();
        let to = v["phone"].as_str();
        let paths = |k: &str| {
            v[k].as_array().into_iter().flatten().filter_map(|p| p.as_str()).map(PathBuf::from).collect::<Vec<_>>()
        };
        Ok(match v["do"].as_str().unwrap_or("") {
            "state" => self.state(),
            "pair" => {
                if v["on"] == true {
                    self.pair_start()
                } else {
                    self.pair_stop()
                }
                Value::Null
            }
            "appcode" => {
                let (n, d) = pair::picture(APP)?;
                json!({
                    "size": n,
                    "dots": d.iter().map(|b| if *b { '1' } else { '0' }).collect::<String>(),
                    "link": APP
                })
            }
            "answer" => {
                self.pair_answer(v["yes"] == true);
                Value::Null
            }
            "unpair" => {
                self.forget(&s("id"));
                Value::Null
            }
            "pause" => {
                self.pause(v["on"] == true);
                Value::Null
            }
            "set" => {
                let mut all = serde_json::to_value(self.settings())?;
                let k = s("key");
                if let ("clip_out" | "clip_in", Some(on)) = (k.as_str(), v["value"].as_bool()) {
                    self.share(k == "clip_out", on)?;
                    self.tell(json!({"t": "set", "key": k}));
                    return Ok(Value::Null);
                }
                if all.get(&k).is_none() {
                    bail!("no such setting")
                }
                all[&k] = v["value"].clone();
                if let ("inbox" | "photos", Some(d)) = (k.as_str(), v["value"].as_str()) {
                    if !files::writable(Path::new(d)) {
                        bail!("LinkWand can't save in that folder. Choose another one")
                    }
                    self.places.0.lock().unwrap().remove(Path::new(d));
                }
                let new: config::Settings = serde_json::from_value(all)?;
                let (off, free, mute) = (!new.webcam, !new.control, !new.notices);
                self.edit(|c| c.settings = new)?;
                if free {
                    for l in self.all() {
                        self.let_go(&l)
                    }
                }
                if mute {
                    self.notices_wipe(None)
                }
                if off {
                    self.stop_cam("Switched off on the PC")
                }
                self.tell_phones();
                self.poke();
                self.tell(json!({"t": "set", "key": k}));
                Value::Null
            }
            "addrs" => {
                let a: Vec<String> = v["list"]
                    .as_array()
                    .into_iter()
                    .flatten()
                    .filter_map(|x| x.as_str())
                    .map(|x| x.trim().to_string())
                    .filter(|x| x.parse::<SocketAddr>().is_ok())
                    .take(10)
                    .collect();
                let n = a.len();
                self.edit(|c| c.addrs = a)?;
                self.woke.notify_waiters();
                self.poke();
                json!(n)
            }
            "send" => json!(self.send_files(
                paths("paths"),
                to,
                v["into"].as_str().filter(|p| !p.is_empty()).map(String::from)
            )?),
            "stop" => {
                if let Some(m) = self.moves.lock().unwrap().iter().find(|m| m.id == s("id")) {
                    m.p.stop.store(true, Relaxed);
                    if *m.state.lock().unwrap() == "wait" {
                        *m.state.lock().unwrap() = "stopped"
                    }
                }
                self.poke();
                Value::Null
            }
            // What failed or was stopped, once more, as long as this PC started it.
            "again" => {
                let m = {
                    let mut ms = self.moves.lock().unwrap();
                    let i =
                        ms.iter().position(|m| m.id == s("id") && m.again()).context("That can't be tried again")?;
                    ms.remove(i).unwrap()
                };
                if m.out {
                    json!({"id": self.send_files(m.paths.clone(), Some(&m.phone), m.into.lock().unwrap().clone())?})
                } else if let Some((w, d)) = m.what.lock().unwrap().clone() {
                    let (e, t) = (self.clone(), m.title.lock().unwrap().clone());
                    let id = m.phone.clone();
                    self.rt.spawn(async move {
                        let _ = e.fetch(id, w, t, d).await;
                    });
                    Value::Null
                } else {
                    Value::Null
                }
            }
            "tidy" => {
                self.moves.lock().unwrap().retain(|m| matches!(*m.state.lock().unwrap(), "go" | "wait"));
                self.poke();
                Value::Null
            }
            "clip" => {
                let c = self
                    .clips
                    .lock()
                    .unwrap()
                    .iter()
                    .find(|c| Some(c.0) == v["at"].as_i64())
                    .map(|c| c.2.clone())
                    .context("That copy is gone")?;
                if v["to"] == "phone" {
                    self.send_clip(&c, true)
                } else {
                    let e = self.clone();
                    *self.last_clip.lock().unwrap() = (clip_hash(&c), None);
                    tokio::task::spawn_blocking(move || e.desk.set_clip(&c)).await??
                }
                Value::Null
            }
            "clips_clear" => {
                self.clips.lock().unwrap().clear();
                self.poke();
                Value::Null
            }
            "text" => {
                let c = Clip::Text(s("text"));
                self.send_clip(&c, true);
                self.keep_clip(false, c);
                Value::Null
            }
            "find_phone" => {
                let id = self.pick(to)?;
                let l = self.live.lock().unwrap().get(&id).cloned().context("The phone isn't connected")?;
                let _ = l.tx.send(Frame::msg(json!({"t": "ring", "on": v["on"] != false})));
                Value::Null
            }
            "ask" => {
                let id = self.pick(to)?;
                let (mut a, b) = self.ask(&id, v["q"].clone()).await?;
                if !b.is_empty() {
                    a["data"] = json!(base64::Engine::encode(&base64::engine::general_purpose::STANDARD, &b))
                }
                a
            }
            "fetch" => {
                let id = self.pick(to)?;
                let (e, w, t, d) = (self.clone(), v["items"].clone(), s("title"), v["dir"].as_str().map(PathBuf::from));
                let open = v["open"] == true;
                self.rt.spawn(async move {
                    if let Ok(g) = e.clone().fetch(id, w, t, d).await {
                        if open {
                            if let Some(p) = g.first().cloned() {
                                let _ = tokio::task::spawn_blocking(move || e.desk.open(&p.to_string_lossy())).await;
                            }
                        }
                    }
                });
                Value::Null
            }
            "open" => {
                let e = self.clone();
                let p = s("path");
                if !Path::new(&p).exists() {
                    bail!("It's no longer there")
                }
                tokio::task::spawn_blocking(move || e.desk.open(&p)).await??;
                Value::Null
            }
            "reveal" => {
                let e = self.clone();
                let p = PathBuf::from(s("path"));
                tokio::task::spawn_blocking(move || e.desk.reveal(&p)).await??;
                Value::Null
            }
            x if x == "notices" || x.starts_with("notices:") => self.notices_ui(&v).await?,
            x if x.starts_with("cam:") => {
                let c = self.desk.cam().context("This PC can't be a webcam")?;
                tokio::task::spawn_blocking(move || c.ui(&v)).await??
            }
            x => bail!("unknown: {x}"),
        })
    }
}

impl Move {
    fn again(&self) -> bool {
        matches!(*self.state.lock().unwrap(), "failed" | "stopped")
            && (!self.paths.is_empty() || self.what.lock().unwrap().is_some())
    }

    fn new(id: String, out: bool, phone: &str, title: &str, paths: Vec<PathBuf>) -> Arc<Move> {
        Arc::new(Move {
            id,
            out,
            phone: phone.into(),
            title: Mutex::new(title.chars().take(120).collect()),
            state: Mutex::new("wait"),
            err: Default::default(),
            p: Progress::default(),
            got: Default::default(),
            at: now(),
            paths,
            into: Default::default(),
            what: Default::default(),
            memo: Default::default(),
            no: Default::default(),
            rate: Mutex::new((Instant::now(), 0, 0.0)),
        })
    }
}

/// When to ask every address nearby. Often at first. A phone that stays away for long is asked for about once a minute,
/// so no network takes this for snooping.
fn sweeps(round: u32) -> bool {
    round % if round < 200 { 6 } else { 18 } == 2
}

/// The list stays short, but nothing that still moves falls off it.
fn trim(l: &mut VecDeque<Arc<Move>>) {
    while l.len() > 60 {
        let Some(i) = l.iter().rposition(|m| !matches!(*m.state.lock().unwrap(), "go" | "wait")) else { return };
        l.remove(i);
    }
}

/// A folder in few words, the way the phone says where things went.
fn short(p: &Path) -> String {
    let n = |p: &Path| p.file_name().map(|n| n.to_string_lossy().into_owned());
    match (p.parent().and_then(n), n(p)) {
        (Some(a), Some(b)) => format!("{a}, {b}"),
        (None, Some(b)) => b,
        _ => p.display().to_string(),
    }
}

/// What was picked, as people see it: a whole folder counts as one thing and goes by its own name.
fn title(l: &files::Load) -> String {
    let mut all = std::collections::HashSet::new();
    let mut first = "";
    for n in l.items.iter().map(|i| i.name.as_str()).chain(l.empty.iter().map(|e| e.as_str())) {
        let n = n.trim_start_matches('/').split('/').next().unwrap_or(n);
        if all.is_empty() {
            first = n
        }
        all.insert(n);
    }
    if all.len() < 2 {
        first.into()
    } else {
        format!("{first} and {} more", all.len() - 1)
    }
}
/// Where the phone's side of this app is.
const OTHER: &str = "another phone answered";
const APP: &str = "https://github.com/gazzycodes/linkwand/raw/apk/LinkWand.apk";
/// Only web pages may be opened by the other side, never programs or files.
pub fn web(u: &str) -> bool {
    let l = u.trim().to_lowercase();
    (l.starts_with("https://") || l.starts_with("http://"))
        && u.len() < 8000
        && !u.chars().any(|c| c.is_control() || c == '"')
}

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

/// The largest picture that travels as it is.
const LARGE: usize = 16 << 20;
/// A large picture as a JPEG that fits, if there is a way.
fn photo(b: &[u8]) -> Option<Vec<u8>> {
    let p = image::load_from_memory(b).ok()?.to_rgb8();
    [92, 75, 50].into_iter().find_map(|q| {
        let mut o = vec![];
        p.write_with_encoder(image::codecs::jpeg::JpegEncoder::new_with_quality(&mut o, q)).ok()?;
        (o.len() <= LARGE).then_some(o)
    })
}

pub fn thumb(p: &Path, n: u32) -> Result<Vec<u8>> {
    let mut r = image::ImageReader::open(p)?.with_guessed_format()?;
    let mut l = image::Limits::default();
    l.max_alloc = Some(400 << 20);
    r.limits(l);
    let i = r.decode()?.thumbnail(n, n);
    let mut o = std::io::Cursor::new(Vec::new());
    if i.color().has_alpha() {
        i.write_to(&mut o, image::ImageFormat::Png)?
    } else {
        i.to_rgb8().write_with_encoder(image::codecs::jpeg::JpegEncoder::new_with_quality(&mut o, 80))?
    }
    Ok(o.into_inner())
}
