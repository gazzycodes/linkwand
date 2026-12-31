//! What the PC's own window shows and asks for.
use super::*;

impl Engine {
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
            "set" => self.set(&s("key"), &v["value"])?,
            "addrs" => json!(self.set_addresses(&v["list"])?),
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
            "again" => self.again(&s("id"))?,
            "tidy" => {
                self.moves.lock().unwrap().retain(|m| matches!(*m.state.lock().unwrap(), "go" | "wait"));
                self.poke();
                Value::Null
            }
            "clip" => self.use_clip(v["at"].as_i64(), v["to"] == "phone").await?,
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
            "fetch" => self.fetch_for(&v)?,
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

    /// One of the Settings. What it switches off stops at once.
    fn set(self: &Arc<Self>, key: &str, value: &Value) -> Result<Value> {
        if let ("clip_out" | "clip_in", Some(on)) = (key, value.as_bool()) {
            self.share(key == "clip_out", on)?;
            self.tell(json!({"t": "set", "key": key}));
            return Ok(Value::Null);
        }
        let mut all = serde_json::to_value(self.settings())?;
        if all.get(key).is_none() {
            bail!("no such setting")
        }
        all[key] = value.clone();
        if let ("inbox" | "photos", Some(d)) = (key, value.as_str()) {
            if !files::writable(Path::new(d)) {
                bail!("LinkWand can't save in that folder. Choose another one")
            }
            self.places.0.lock().unwrap().remove(Path::new(d));
        }
        let new: config::Settings = serde_json::from_value(all)?;
        self.edit(|c| c.settings = new.clone())?;
        if !new.control {
            for l in self.all() {
                self.let_go(&l)
            }
        }
        if !new.notices {
            self.notices_wipe(None)
        }
        if !new.webcam {
            self.stop_cam("Switched off on the PC")
        }
        self.tell_phones();
        self.poke();
        self.tell(json!({"t": "set", "key": key}));
        Ok(Value::Null)
    }

    /// Where to look for phones that don't answer by themselves. Says how many of these were addresses.
    fn set_addresses(&self, list: &Value) -> Result<usize> {
        let a: Vec<String> = list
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
        Ok(n)
    }

    /// What failed or was stopped, once more, as long as this PC started it.
    fn again(self: &Arc<Self>, id: &str) -> Result<Value> {
        let m = {
            let mut ms = self.moves.lock().unwrap();
            let i = ms.iter().position(|m| m.id == id && m.again()).context("That can't be tried again")?;
            ms.remove(i).unwrap()
        };
        if m.out {
            let into = m.into.lock().unwrap().clone();
            return Ok(json!({"id": self.send_files(m.paths.clone(), Some(&m.phone), into)?}));
        }
        if let Some((what, dir)) = m.what.lock().unwrap().clone() {
            let (e, id, title) = (self.clone(), m.phone.clone(), m.title.lock().unwrap().clone());
            self.rt.spawn(async move {
                let _ = e.fetch(id, what, title, dir).await;
            });
        }
        Ok(Value::Null)
    }

    /// An earlier copy goes to the phone, or back into this PC's clipboard.
    async fn use_clip(self: &Arc<Self>, at: Option<i64>, to_phone: bool) -> Result<Value> {
        let clip = {
            let all = self.clips.lock().unwrap();
            all.iter().find(|c| Some(c.0) == at).map(|c| c.2.clone()).context("That copy is gone")?
        };
        if to_phone {
            self.send_clip(&clip, true)
        } else {
            let e = self.clone();
            *self.last_clip.lock().unwrap() = (clip_hash(&clip), None);
            tokio::task::spawn_blocking(move || e.desk.set_clip(&clip)).await??
        }
        Ok(Value::Null)
    }

    /// Gets files from the phone, and opens the first one if that was the wish.
    fn fetch_for(self: &Arc<Self>, v: &Value) -> Result<Value> {
        let id = self.pick(v["phone"].as_str())?;
        let (e, what, open) = (self.clone(), v["items"].clone(), v["open"] == true);
        let title = v["title"].as_str().unwrap_or("").to_string();
        let dir = v["dir"].as_str().map(PathBuf::from);
        self.rt.spawn(async move {
            let got = e.clone().fetch(id, what, title, dir).await.unwrap_or_default();
            if let Some(p) = got.first().cloned().filter(|_| open) {
                let _ = tokio::task::spawn_blocking(move || e.desk.open(&p.to_string_lossy())).await;
            }
        });
        Ok(Value::Null)
    }
}

pub(super) const APP: &str = "https://github.com/gazzycodes/linkwand/raw/apk/LinkWand.apk";

/// Only web pages may be opened by the other side, never programs or files.
pub fn web(u: &str) -> bool {
    let l = u.trim().to_lowercase();
    (l.starts_with("https://") || l.starts_with("http://"))
        && u.len() < 8000
        && !u.chars().any(|c| c.is_control() || c == '"')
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
