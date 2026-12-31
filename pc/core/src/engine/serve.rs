//! What a phone may ask of the PC, and the answer to it.
use super::*;

impl Engine {
    pub(super) fn serve(&self, id: &str, v: Value) -> Frame {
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

    pub(super) fn give(&self, id: &str, got: &Value) {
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
    pub(super) fn aim(&self, id: &str, on: bool, keep: bool) -> Result<Value> {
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

    pub(super) fn respond(&self, id: &str, v: &Value) -> Result<(Value, Vec<u8>)> {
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

    pub(super) fn search(&self, text: &str, under: Option<&str>) -> Vec<Value> {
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
    pub(super) async fn answer(self: Arc<Self>, id: &str, to: SocketAddr, n: Value) -> Result<()> {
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
}
