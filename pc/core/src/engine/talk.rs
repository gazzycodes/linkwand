//! What comes in over a link and what goes out on it: the pointer, the clipboard, how the PC is doing.
use super::*;

impl Engine {
    pub(super) fn told(&self) -> Value {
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

    pub(super) fn tell_phones(&self) {
        self.say(false, json!({"t": "settings", "settings": self.told()}));
    }

    /// The phone turned one of the clipboard's switches, maybe while the two were apart.
    pub(super) fn shared(&self, v: &Value) {
        let mut s = self.settings();
        if s.merge(v) {
            let _ = self.edit(|c| {
                c.settings.merge(v);
            });
            self.tell_phones();
            self.poke()
        }
    }

    pub(super) fn steer(&self, v: &[input::Input], l: &Live) {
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

    pub(super) fn hear(self: Arc<Self>, id: &str, l: &Arc<Live>, v: Value, blob: Vec<u8>) {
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

    pub(super) fn keep_clip(&self, from_phone: bool, c: Clip) {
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
    pub(super) fn send_clip(&self, c: &Clip, asked: bool) {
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
}

pub(super) fn clip_hash(c: &Clip) -> [u8; 32] {
    match c {
        Clip::Text(t) => sha256(t.replace("\r\n", "\n").as_bytes()),
        Clip::Image(b) => sha256(b),
        Clip::Files(f) => sha256(format!("{f:?}").as_bytes()),
    }
}

/// The largest picture that travels as it is.
pub(super) const LARGE: usize = 16 << 20;

/// A large picture as a JPEG that fits, if there is a way.
pub(super) fn photo(b: &[u8]) -> Option<Vec<u8>> {
    let p = image::load_from_memory(b).ok()?.to_rgb8();
    [92, 75, 50].into_iter().find_map(|q| {
        let mut o = vec![];
        p.write_with_encoder(image::codecs::jpeg::JpegEncoder::new_with_quality(&mut o, q)).ok()?;
        (o.len() <= LARGE).then_some(o)
    })
}
