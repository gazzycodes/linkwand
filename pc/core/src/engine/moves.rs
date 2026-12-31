//! Files on their way, in both directions.
use super::*;

impl Engine {
    pub(super) fn finish(&self, m: &Arc<Move>, r: Result<Vec<PathBuf>>, hint: &Value) -> Result<()> {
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

    pub(super) async fn side(self: &Arc<Self>, id: &str) -> Result<Arc<Side>> {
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

    pub(super) fn pick(&self, id: Option<&str>) -> Result<String> {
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
    pub(super) async fn fetch(
        self: Arc<Self>,
        id: String,
        what: Value,
        t: String,
        dir: Option<PathBuf>,
    ) -> Result<Vec<PathBuf>> {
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

    pub(super) fn moves_json(&self) -> Value {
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
    pub(super) paths: Vec<PathBuf>,
    pub(super) into: Mutex<Option<String>>,
    pub(super) what: Mutex<Option<(Value, Option<PathBuf>)>>,
    pub(super) memo: tokio::sync::Mutex<Memo>,
    /// Why it can't go on. The phone may ask again before it has heard.
    pub(super) no: Mutex<String>,
    pub(super) rate: Mutex<(Instant, u64, f64)>,
}

impl Move {
    pub(super) fn again(&self) -> bool {
        matches!(*self.state.lock().unwrap(), "failed" | "stopped")
            && (!self.paths.is_empty() || self.what.lock().unwrap().is_some())
    }

    pub(super) fn new(id: String, out: bool, phone: &str, title: &str, paths: Vec<PathBuf>) -> Arc<Move> {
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

/// The list stays short, but nothing that still moves falls off it.
pub(super) fn trim(l: &mut VecDeque<Arc<Move>>) {
    while l.len() > 60 {
        let Some(i) = l.iter().rposition(|m| !matches!(*m.state.lock().unwrap(), "go" | "wait")) else { return };
        l.remove(i);
    }
}

/// A folder in few words, the way the phone says where things went.
pub(super) fn short(p: &Path) -> String {
    let n = |p: &Path| p.file_name().map(|n| n.to_string_lossy().into_owned());
    match (p.parent().and_then(n), n(p)) {
        (Some(a), Some(b)) => format!("{a}, {b}"),
        (None, Some(b)) => b,
        _ => p.display().to_string(),
    }
}

/// What was picked, as people see it: a whole folder counts as one thing and goes by its own name.
pub(super) fn title(l: &files::Load) -> String {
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
