//! The phone's notifications on this PC. The phone decides what gets here. It lives in memory only: what they say is
//! never written to a file or a log, and it is gone when the phone clears it, when it's switched off, and when LinkWand
//! closes.
use crate::engine::{now, Engine};
use anyhow::{bail, Context, Result};
use serde_json::{json, Value};
use std::collections::{HashMap, VecDeque};
use std::sync::{
    atomic::{AtomicBool, AtomicU64, Ordering::Relaxed},
    Arc, Mutex,
};
use std::time::{Duration, Instant};
use tokio::time::{sleep, timeout};

const MOST: usize = 100;
/// After this long without the phone, what it said is let go.
const KEPT: Duration = Duration::from_secs(12 * 3600);

/// What the computer puts on its screen for a moment.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Pop {
    pub n: u64,
    pub title: String,
    pub text: String,
    pub app: String,
    /// The words in the empty answer box, when it can be answered.
    pub reply: Option<String>,
    pub quick: Vec<String>,
    pub acts: Vec<(String, String)>,
    pub code: Option<String>,
    pub face: Vec<u8>,
    pub round: bool,
    pub pic: Vec<u8>,
    pub sound: bool,
}

struct One {
    n: u64,
    key: String,
    v: Value,
    at: i64,
    new: bool,
    /// What was typed and couldn't be sent.
    draft: String,
    err: String,
    sent: Vec<String>,
    busy: bool,
}

#[derive(Default)]
pub struct Notices {
    list: Mutex<HashMap<String, Vec<One>>>,
    next: AtomicU64,
    /// Cleared here but kept on the phone: they stay away until they say something new.
    hid: Mutex<HashMap<(String, String), String>>,
    icons: Mutex<HashMap<String, Vec<u8>>>,
    /// Waiting to be told together: after a gap, while the PC is locked, or when too many come at once.
    heap: Mutex<Vec<u64>>,
    stirring: AtomicBool,
    lately: Mutex<VecDeque<Instant>>,
    /// Somebody looks at the page right now, so nothing has to pop up. And which one a click asked for.
    watched: AtomicBool,
    asked: AtomicU64,
    away: Mutex<HashMap<String, Instant>>,
}

fn cut(v: &Value, most: usize) -> String {
    v.as_str().unwrap_or("").chars().filter(|c| *c == '\n' || !c.is_control()).take(most).collect()
}

fn print(v: &Value) -> String {
    format!("{}\n{}\n{}", v["title"], v["text"], v["lines"])
}

fn list(v: &Value) -> Vec<String> {
    v.as_array().into_iter().flatten().filter_map(|x| x.as_str()).map(String::from).collect()
}

/// Only what is known, and never longer than it can be shown.
fn tidy(v: &Value) -> Value {
    let lines: Vec<Value> = v["lines"]
        .as_array()
        .into_iter()
        .flatten()
        .take(6)
        .map(|l| json!({"who": cut(&l["who"], 100), "text": cut(&l["text"], 1500), "me": l["me"] == true}))
        .collect();
    let acts: Vec<Value> = v["acts"]
        .as_array()
        .into_iter()
        .flatten()
        .take(3)
        .map(|a| json!({"k": cut(&a["k"], 6), "n": cut(&a["n"], 40)}))
        .collect();
    let reply = if v["reply"].is_object() {
        json!({
            "label": cut(&v["reply"]["label"], 30),
            "quick": v["reply"]["quick"].as_array().into_iter().flatten().take(3).map(|q| cut(q, 60)).collect::<Vec<_>>()
        })
    } else {
        Value::Null
    };
    json!({
        "app": cut(&v["app"], 200),
        "name": cut(&v["name"], 60),
        "title": cut(&v["title"], 200),
        "text": cut(&v["text"], 4000),
        "sub": cut(&v["sub"], 100),
        "lines": lines,
        "acts": acts,
        "reply": reply,
        "clear": v["clear"] == true,
        "hidden": cut(&v["hidden"], 10),
        "code": cut(&v["code"], 12),
        "face": v["face"] == true,
        "pic": v["pic"] == true,
        "mine": v["mine"] == true
    })
}

/// Why the words aren't here, for people.
pub fn why(hidden: &str) -> &'static str {
    match hidden {
        "android" => "Something new. Android keeps its words on the phone.",
        "code" => "A sign-in code came. It stays on the phone.",
        "" => "",
        _ => "Something new. Its words stay on the phone.",
    }
}

impl Notices {
    fn all<T>(&self, f: impl FnOnce(&mut HashMap<String, Vec<One>>) -> T) -> T {
        f(&mut self.list.lock().unwrap())
    }

    fn one<T>(&self, n: u64, f: impl FnOnce(&str, &mut One) -> T) -> Option<T> {
        self.all(|l| {
            l.iter_mut()
                .find_map(|(p, v)| v.iter_mut().find(|o| o.n == n).map(|o| (p.clone(), o)))
                .map(|(p, o)| f(&p, o))
        })
    }

    /// How many nobody has looked at yet, and how many there are.
    pub fn count(&self) -> Value {
        self.all(|l| {
            let a: Vec<&One> = l.values().flatten().collect();
            json!({"new": a.iter().filter(|o| o.new).count(), "all": a.len()})
        })
    }

    /// Its number, and whether it is worth interrupting someone. Nothing when it changes nothing here.
    fn take(&self, phone: &str, v: &Value) -> Option<(u64, bool)> {
        let key = v["id"].as_str().filter(|k| !k.is_empty() && k.len() < 1000)?.to_string();
        let at = now() - v["ago"].as_i64().unwrap_or(0).clamp(0, 366 * 86_400_000);
        let t = tidy(v);
        let fresh = v["fresh"] == true;
        {
            let mut h = self.hid.lock().unwrap();
            let k = (phone.to_string(), key.clone());
            if let Some(p) = h.get(&k) {
                if *p == print(&t) {
                    return None;
                }
                h.remove(&k);
            }
        }
        self.all(|l| {
            let l = l.entry(phone.into()).or_default();
            if let Some(i) = l.iter().position(|o| o.key == key) {
                let mut o = l.remove(i);
                let same = print(&o.v) == print(&t);
                if !same {
                    o.at = at;
                    o.sent.clear();
                    if fresh {
                        o.new = true
                    }
                }
                o.v = t;
                let n = o.n;
                l.insert(if same { i } else { 0 }, o);
                return Some((n, fresh && !same));
            }
            let n = self.next.fetch_add(1, Relaxed) + 1;
            let i = l.iter().position(|o| o.at <= at).unwrap_or(l.len());
            l.insert(
                i,
                One {
                    n,
                    key,
                    v: t,
                    at,
                    new: fresh,
                    draft: String::new(),
                    err: String::new(),
                    sent: vec![],
                    busy: false,
                },
            );
            l.truncate(MOST);
            Some((n, fresh))
        })
    }

    /// Takes away what doesn't fit. Answers with the numbers of what went.
    fn keep(&self, phone: &str, f: impl Fn(&One) -> bool) -> Vec<u64> {
        self.all(|l| {
            let mut gone = vec![];
            if let Some(l) = l.get_mut(phone) {
                l.retain(|o| {
                    let k = f(o);
                    if !k {
                        gone.push(o.n)
                    }
                    k
                })
            }
            gone
        })
    }

    fn exists(&self, n: u64) -> bool {
        self.one(n, |_, _| ()).is_some()
    }
}

impl Engine {
    fn notices_news(&self) {
        self.tell(json!({"t": "notices", "count": self.notices.count()}))
    }

    fn away(&self, gone: Vec<u64>) {
        if !gone.is_empty() {
            for n in gone {
                self.desk.unpop(Some(n))
            }
            self.notices_news()
        }
    }

    /// Everything of one phone, or of all, leaves this PC at once.
    pub(crate) fn notices_wipe(&self, phone: Option<&str>) {
        let gone: Vec<u64> = self.notices.all(|l| match phone {
            Some(p) => l.remove(p).into_iter().flatten().map(|o| o.n).collect(),
            None => std::mem::take(l).into_values().flatten().map(|o| o.n).collect(),
        });
        self.notices.hid.lock().unwrap().retain(|k, _| phone.is_some_and(|p| k.0 != p));
        self.notices.away.lock().unwrap().retain(|k, _| phone.is_some_and(|p| k != p));
        if phone.is_none() {
            self.notices.icons.lock().unwrap().clear();
            self.desk.unpop(None)
        }
        self.away(gone)
    }

    /// The phone left. What it said stays readable for a while, for those who sit here without it.
    pub(crate) fn notices_left(&self, phone: &str) {
        self.notices.away.lock().unwrap().insert(phone.into(), Instant::now());
        self.notices_news()
    }

    pub(crate) fn notices_tick(&self) {
        let old: Vec<String> = self
            .notices
            .away
            .lock()
            .unwrap()
            .iter()
            .filter(|(_, t)| t.elapsed() > KEPT)
            .map(|(k, _)| k.clone())
            .collect();
        for p in old {
            self.notices_wipe(Some(&p))
        }
    }

    pub(crate) fn notice(self: &Arc<Self>, phone: &str, v: &Value) {
        let s = self.settings();
        if self.paused() || !s.notices {
            return;
        }
        self.notices.away.lock().unwrap().remove(phone);
        match v["t"].as_str() {
            Some("notice-gone") => {
                let ids = list(&v["ids"]);
                self.notices.hid.lock().unwrap().retain(|k, _| k.0 != phone || !ids.contains(&k.1));
                self.away(self.notices.keep(phone, |o| !ids.contains(&o.key)))
            }
            Some("notice-all") => {
                let ids = list(&v["ids"]);
                self.notices.hid.lock().unwrap().retain(|k, _| k.0 != phone || ids.contains(&k.1));
                self.away(self.notices.keep(phone, |o| ids.contains(&o.key)));
                self.notices_news()
            }
            _ => {
                let Some((n, worth)) = self.notices.take(phone, v) else { return };
                self.notices_news();
                let app = v["app"].as_str().unwrap_or("");
                // Your own answer came back as part of the conversation, so its pop-up has done its work.
                if v["mine"] == true {
                    self.desk.unpop(Some(n));
                    return;
                }
                if !worth
                    || !s.notices_pop
                    || self.notices.watched.load(Relaxed)
                    || s.notices_busy && v["busy"] == true
                    || s.notices_quiet.iter().any(|q| q.0 == app)
                {
                    return;
                }
                let many = {
                    let mut l = self.notices.lately.lock().unwrap();
                    while l.front().is_some_and(|t| t.elapsed() > Duration::from_secs(8)) {
                        l.pop_front();
                    }
                    l.push_back(Instant::now());
                    l.len() > 4
                };
                if v["late"] == true || many || self.desk.locked() || self.notices.stirring.load(Relaxed) {
                    self.heap(n)
                } else {
                    let e = self.clone();
                    self.rt.spawn(async move { e.pop(n).await });
                }
            }
        }
    }

    /// Told together once things have calmed down and somebody is there to see it.
    fn heap(self: &Arc<Self>, n: u64) {
        {
            let mut h = self.notices.heap.lock().unwrap();
            if !h.contains(&n) {
                h.push(n)
            }
        }
        if self.notices.stirring.swap(true, Relaxed) {
            return;
        }
        let e = Arc::downgrade(self);
        self.rt.spawn(async move {
            let mut len = 0;
            loop {
                sleep(Duration::from_millis(1500)).await;
                let Some(e) = e.upgrade() else { return };
                let now = e.notices.heap.lock().unwrap().len();
                if now != len || e.desk.locked() {
                    len = now;
                    continue;
                }
                e.notices.stirring.store(false, Relaxed);
                let l: Vec<u64> = std::mem::take(&mut *e.notices.heap.lock().unwrap())
                    .into_iter()
                    .filter(|n| e.notices.one(*n, |_, o| o.new) == Some(true))
                    .collect();
                if l.len() < 3 {
                    for n in l {
                        e.pop(n).await
                    }
                } else if !e.notices.watched.load(Relaxed) {
                    let mut names: Vec<String> = vec![];
                    for n in &l {
                        if let Some(x) = e.notices.one(*n, |_, o| o.v["name"].as_str().unwrap_or("").to_string()) {
                            if !names.contains(&x) {
                                names.push(x)
                            }
                        }
                    }
                    let rest = names.len().saturating_sub(3);
                    let text =
                        if rest > 0 { format!("{} and {rest} more", names[..3].join(", ")) } else { names.join(", ") };
                    e.desk.pop(&Pop {
                        n: 0,
                        title: format!("{} new from your phone", l.len()),
                        text,
                        sound: e.settings().notices_sound,
                        ..Default::default()
                    })
                }
                return;
            }
        });
    }

    async fn pop(self: &Arc<Self>, n: u64) {
        let s = self.settings();
        let Some((phone, key, v)) = self.notices.one(n, |p, o| (p.to_string(), o.key.clone(), o.v.clone())) else {
            return;
        };
        let t = |k: &str| v[k].as_str().unwrap_or("").to_string();
        let hidden = t("hidden");
        let mut p = Pop { n, app: t("name"), sound: s.notices_sound, ..Default::default() };
        if !s.notices_words {
            p.title = p.app.clone();
            p.text = "Something new. Click to see it.".into()
        } else if !hidden.is_empty() {
            p.title = if t("title").is_empty() { p.app.clone() } else { t("title") };
            p.text = why(&hidden).into()
        } else {
            p.title = if t("title").is_empty() { p.app.clone() } else { t("title") };
            p.text = t("text");
            if let Some(l) = v["lines"].as_array().and_then(|l| l.last()) {
                let who = l["who"].as_str().unwrap_or("");
                if !who.is_empty() && who != p.title {
                    p.text = format!("{who}: {}", p.text)
                }
            }
            if v["reply"].is_object() {
                p.reply = Some(v["reply"]["label"].as_str().filter(|l| !l.is_empty()).unwrap_or("Reply").into());
                p.quick = list(&v["reply"]["quick"])
            }
            p.acts = v["acts"]
                .as_array()
                .into_iter()
                .flatten()
                .filter_map(|a| Some((a["k"].as_str()?.to_string(), a["n"].as_str()?.to_string())))
                .collect();
            p.code = Some(t("code")).filter(|c| !c.is_empty());
            // A picture is nice to have and never worth waiting for.
            let get = |q: Value, ms: u64| {
                let (e, phone) = (self.clone(), phone.clone());
                async move {
                    timeout(Duration::from_millis(ms), e.ask(&phone, q))
                        .await
                        .ok()
                        .and_then(|r| r.ok())
                        .map(|r| r.1)
                        .unwrap_or_default()
                }
            };
            let (face, pic) = tokio::join!(
                async {
                    if v["face"] == true {
                        get(json!({"t": "notice:face", "id": key}), 1200).await
                    } else {
                        vec![]
                    }
                },
                async {
                    if v["pic"] == true {
                        get(json!({"t": "notice:pic", "id": key}), 1800).await
                    } else {
                        vec![]
                    }
                }
            );
            p.round = !face.is_empty();
            p.face = face;
            p.pic = pic;
        }
        if p.face.is_empty() {
            p.face = timeout(Duration::from_millis(1200), self.icon(&phone, &t("app")))
                .await
                .ok()
                .and_then(|r| r.ok())
                .unwrap_or_default()
        }
        // It may have been cleared on the phone in the meantime, or the PC locked.
        if !self.notices.exists(n) || self.paused() {
            return;
        }
        if self.desk.locked() {
            self.heap(n);
            return;
        }
        self.desk.pop(&p)
    }

    async fn icon(self: &Arc<Self>, phone: &str, app: &str) -> Result<Vec<u8>> {
        if let Some(b) = self.notices.icons.lock().unwrap().get(app) {
            return Ok(b.clone());
        }
        let b = self.ask(phone, json!({"t": "notice:icon", "app": app})).await?.1;
        if b.is_empty() {
            bail!("no picture")
        }
        let mut i = self.notices.icons.lock().unwrap();
        if i.len() > 200 {
            i.clear()
        }
        i.insert(app.into(), b.clone());
        Ok(b)
    }

    /// A click or an answer in a pop-up.
    pub(crate) fn notice_told(self: &Arc<Self>, v: Value) {
        let e = self.clone();
        let n = v["n"].as_u64().unwrap_or(0);
        self.rt.spawn(async move {
            let r = match v["do"].as_str().unwrap_or("") {
                "open" => {
                    e.notices.asked.store(n, Relaxed);
                    e.desk.note("notices", "");
                    e.notices_news();
                    Ok(())
                }
                "reply" => e.reply(n, v["text"].as_str().unwrap_or("")).await,
                "act" => e.press(n, v["k"].as_str().unwrap_or("")).await,
                "clear" => e.clear(vec![n]).await,
                "copy" => e.copy(n),
                _ => Ok(()),
            };
            if let Err(x) = r {
                if !e.notices.watched.load(Relaxed) {
                    e.desk.pop(&Pop {
                        n,
                        title: if v["do"] == "reply" { "Your answer didn't go out" } else { "That didn't work" }.into(),
                        text: format!("{x:#}"),
                        ..Default::default()
                    })
                }
            }
        });
    }

    async fn reply(self: &Arc<Self>, n: u64, text: &str) -> Result<()> {
        let text = text.trim().to_string();
        if text.is_empty() {
            bail!("There is nothing to send")
        }
        let (phone, key) = self
            .notices
            .one(n, |p, o| {
                if o.busy {
                    None
                } else {
                    o.busy = true;
                    o.err.clear();
                    Some((p.to_string(), o.key.clone()))
                }
            })
            .context(GONE)?
            .context("It's on its way already")?;
        self.notices_news();
        let r = if self.live.lock().unwrap().contains_key(&phone) {
            timeout(Duration::from_secs(10), self.ask(&phone, json!({"t": "notice:reply", "id": key, "text": text})))
                .await
                .unwrap_or_else(|_| bail!("The phone took too long"))
                .map(|_| ())
        } else {
            Err(anyhow::anyhow!("The phone isn't here right now"))
        };
        // No answer is not a no: it may have gone out.
        let r = r.map_err(|e| {
            if e.to_string() == "The phone took too long" || e.to_string() == "The link to the phone broke" {
                anyhow::anyhow!("The phone didn't say whether it went out. Look there before you send it again")
            } else {
                e
            }
        });
        self.notices.one(n, |_, o| {
            o.busy = false;
            match &r {
                Ok(()) => {
                    o.draft.clear();
                    o.new = false;
                    o.sent.push(text.clone())
                }
                Err(e) => {
                    o.draft = text.clone();
                    o.err = format!("{e:#}")
                }
            }
        });
        if r.is_ok() {
            self.desk.unpop(Some(n))
        }
        self.notices_news();
        r
    }

    async fn press(self: &Arc<Self>, n: u64, k: &str) -> Result<()> {
        let (phone, key) = self.notices.one(n, |p, o| (p.to_string(), o.key.clone())).context(GONE)?;
        self.ask(&phone, json!({"t": "notice:act", "id": key, "k": k})).await?;
        self.desk.unpop(Some(n));
        Ok(())
    }

    fn copy(&self, n: u64) -> Result<()> {
        let c = self.notices.one(n, |_, o| o.v["code"].as_str().unwrap_or("").to_string()).context(GONE)?;
        if c.is_empty() {
            bail!("There is no code in it")
        }
        self.desk.set_code(&c)
    }

    /// Away from here at once, and on the phone too unless the Settings say otherwise.
    async fn clear(self: &Arc<Self>, which: Vec<u64>) -> Result<()> {
        let there = self.settings().notices_clear;
        let mut ask: HashMap<String, Vec<String>> = HashMap::new();
        let mut gone = vec![];
        self.notices.all(|l| {
            for (p, l) in l.iter_mut() {
                l.retain(|o| {
                    if !which.contains(&o.n) {
                        return true;
                    }
                    gone.push(o.n);
                    if there && o.v["clear"] == true {
                        ask.entry(p.clone()).or_default().push(o.key.clone())
                    }
                    self.notices.hid.lock().unwrap().insert((p.clone(), o.key.clone()), print(&o.v));
                    false
                })
            }
        });
        self.away(gone);
        for (p, ids) in ask {
            if self.live.lock().unwrap().contains_key(&p) {
                self.ask(&p, json!({"t": "notice:clear", "ids": ids})).await?;
            }
        }
        Ok(())
    }

    /// Somebody looks at the page, or doesn't any more.
    pub fn notices_look(&self, on: bool) {
        self.notices.watched.store(on, Relaxed);
        if on {
            let was =
                self.notices.all(|l| l.values_mut().flatten().fold(false, |w, o| std::mem::take(&mut o.new) || w));
            self.desk.unpop(None);
            if was {
                self.notices_news();
            }
        }
    }

    pub(crate) async fn notices_ui(self: &Arc<Self>, v: &Value) -> Result<Value> {
        let n = v["n"].as_u64().unwrap_or(0);
        let on: Vec<String> = self.live.lock().unwrap().keys().cloned().collect();
        let data = |b: Vec<u8>| json!({"data": base64::Engine::encode(&base64::engine::general_purpose::STANDARD, &b)});
        Ok(match v["do"].as_str().unwrap_or("") {
            "notices" => {
                let mut all: Vec<Value> = self.notices.all(|l| {
                    l.iter()
                        .flat_map(|(p, l)| {
                            let on = on.contains(p);
                            l.iter().map(move |o| {
                                let mut v = o.v.clone();
                                v["n"] = json!(o.n);
                                v["at"] = json!(o.at);
                                v["new"] = json!(o.new);
                                v["here"] = json!(on);
                                v["draft"] = json!(o.draft);
                                v["err"] = json!(o.err);
                                v["sent"] = json!(o.sent);
                                v["busy"] = json!(o.busy);
                                v["why"] = json!(why(o.v["hidden"].as_str().unwrap_or("")));
                                v
                            })
                        })
                        .collect()
                });
                all.sort_by_key(|v| -v["at"].as_i64().unwrap_or(0));
                json!({"list": all, "ask": self.notices.asked.swap(0, Relaxed)})
            }
            "notices:look" => {
                self.notices_look(v["on"] == true);
                Value::Null
            }
            "notices:reply" => {
                self.reply(n, v["text"].as_str().unwrap_or("")).await?;
                Value::Null
            }
            "notices:act" => {
                self.press(n, v["k"].as_str().unwrap_or("")).await?;
                Value::Null
            }
            "notices:copy" => {
                self.copy(n)?;
                Value::Null
            }
            "notices:clear" => {
                let l = if v["all"] == true {
                    self.notices.all(|l| l.values().flatten().map(|o| o.n).collect())
                } else {
                    vec![n]
                };
                self.clear(l).await?;
                Value::Null
            }
            "notices:icon" => {
                let (p, a) = self
                    .notices
                    .one(n, |p, o| (p.to_string(), o.v["app"].as_str().unwrap_or("").to_string()))
                    .context(GONE)?;
                data(self.icon(&p, &a).await?)
            }
            k @ ("notices:face" | "notices:pic") => {
                let (p, key) = self.notices.one(n, |p, o| (p.to_string(), o.key.clone())).context(GONE)?;
                data(self.ask(&p, json!({"t": k.replace("notices", "notice"), "id": key})).await?.1)
            }
            // Only an address that stands in it, and only a web page.
            "notices:web" => {
                let u = v["url"].as_str().unwrap_or("").trim().to_string();
                let there = self
                    .notices
                    .one(n, |_, o| {
                        [&o.v["text"], &o.v["title"]]
                            .into_iter()
                            .chain(o.v["lines"].as_array().into_iter().flatten().map(|l| &l["text"]))
                            .any(|t| t.as_str().unwrap_or("").contains(&u))
                    })
                    .context(GONE)?;
                if !there || !crate::engine::web(&u) {
                    bail!("That's no web page")
                }
                let e = self.clone();
                self.rt.spawn_blocking(move || e.desk.open(&u)).await??;
                Value::Null
            }
            // This PC's own choice. The app goes on being listed.
            "notices:quiet" => {
                let (a, name) = (cut(&v["app"], 200), cut(&v["name"], 60));
                if a.is_empty() {
                    bail!("which app?")
                }
                let on = v["on"] == true;
                self.edit(|c| {
                    let q = &mut c.settings.notices_quiet;
                    q.retain(|x| x.0 != a);
                    if on {
                        q.push((a.clone(), name.clone()))
                    }
                })?;
                self.poke();
                Value::Null
            }
            // Off on the phone itself. Only there it can be switched on again.
            "notices:mute" => {
                let (p, a) = self
                    .notices
                    .one(n, |p, o| (p.to_string(), o.v["app"].as_str().unwrap_or("").to_string()))
                    .context(GONE)?;
                self.ask(&p, json!({"t": "notice:mute", "app": a})).await?;
                Value::Null
            }
            x => bail!("unknown: {x}"),
        })
    }
}
const GONE: &str = "It's no longer on the phone";

#[cfg(test)]
mod tests {
    use super::*;
    fn n(id: &str, text: &str, fresh: bool) -> Value {
        json!({
            "id": id,
            "app": "a.b",
            "name": "Chat",
            "title": "Somebody",
            "text": text,
            "ago": 0,
            "clear": true,
            "fresh": fresh
        })
    }

    #[test]
    fn news_interrupts_once() {
        let l = Notices::default();
        let (a, w) = l.take("p", &n("1", "hello", true)).unwrap();
        assert!(w);
        assert_eq!(l.take("p", &n("1", "hello", true)), Some((a, false)), "the same again is no news");
        assert_eq!(l.take("p", &n("1", "more", true)), Some((a, true)));
        assert_eq!(l.take("p", &n("1", "quiet change", false)), Some((a, false)));
        assert_eq!(l.count(), json!({"new": 1, "all": 1}));
        assert!(l.take("p", &json!({"text": "no id"})).is_none());
        assert_ne!(l.take("q", &n("1", "hello", true)).unwrap().0, a, "two phones don't mix");
        assert_eq!(l.keep("p", |o| o.key != "1"), vec![a]);
        assert_eq!(l.count()["all"], 1);
    }

    #[test]
    fn stays_small() {
        let l = Notices::default();
        for i in 0..500 {
            l.take("p", &n(&i.to_string(), &"x".repeat(100_000), true));
        }
        assert_eq!(l.count()["all"], MOST);
        l.all(|l| assert!(l["p"].iter().all(|o| o.v["text"].as_str().unwrap().len() <= 4000)));
        let t = tidy(&json!({
            "title": 5,
            "lines": "no",
            "acts": [1, {"k": "a0", "n": "Do\u{7}ne"}],
            "reply": [],
            "other": "gone"
        }));
        assert_eq!(t["title"], "");
        assert_eq!(t["acts"][1]["n"], "Done");
        assert!(t.get("other").is_none() && t["reply"].is_null());
    }
}
