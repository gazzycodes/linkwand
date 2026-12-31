//! Only in test builds: a small local web server that shows the window's page and lets tests drive the engine.
use crate::{
    cam::Cam,
    desk::{Clip, Desk, Event},
    engine::Engine,
    input::Input,
};
use anyhow::Result;
use serde_json::{json, Value};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use tokio::{
    io::{AsyncBufReadExt, AsyncReadExt, AsyncWriteExt, BufReader},
    net::{TcpListener, TcpStream},
    sync::mpsc::UnboundedSender,
};

pub async fn serve(
    port: u16,
    e: Arc<Engine>,
    tx: UnboundedSender<Event>,
    page: fn(&str) -> Option<(Vec<u8>, &'static str)>,
    probe: Arc<dyn Fn(Value) -> Value + Send + Sync>,
) -> Result<()> {
    let l = TcpListener::bind(("127.0.0.1", port)).await?;
    // What went wrong on the line, for the report.
    {
        let mut ev = e.listen();
        tokio::spawn(async move {
            while let Ok(v) = ev.recv().await {
                if v["t"] == "log" {
                    println!("[pc] {}", v["text"].as_str().unwrap_or(""))
                }
            }
        });
    }
    loop {
        let (c, _) = l.accept().await?;
        let (e, tx, probe) = (e.clone(), tx.clone(), probe.clone());
        tokio::spawn(async move {
            let _ = one(c, e, tx, page, probe).await;
        });
    }
}

async fn one(
    c: TcpStream,
    e: Arc<Engine>,
    tx: UnboundedSender<Event>,
    page: fn(&str) -> Option<(Vec<u8>, &'static str)>,
    probe: Arc<dyn Fn(Value) -> Value + Send + Sync>,
) -> Result<()> {
    let mut c = BufReader::new(c);
    let mut line = String::new();
    c.read_line(&mut line).await?;
    let path = line.split(' ').nth(1).unwrap_or("/").to_string();
    let mut len = 0usize;
    loop {
        let mut h = String::new();
        if c.read_line(&mut h).await? <= 2 {
            break;
        }
        if let Some(v) = h.to_lowercase().strip_prefix("content-length:") {
            len = v.trim().parse()?
        }
    }
    let mut b = vec![0; len];
    c.read_exact(&mut b).await?;
    let v: Value = serde_json::from_slice(&b).unwrap_or(Value::Null);
    let (code, kind, body) = match path.as_str() {
        "/do" => match e.ui(v).await {
            Ok(v) => (200, "application/json", v.to_string().into_bytes()),
            Err(x) => (400, "application/json", json!({"err": format!("{x:#}")}).to_string().into_bytes()),
        },
        "/fake" => {
            let paths = || {
                v["paths"]
                    .as_array()
                    .into_iter()
                    .flatten()
                    .filter_map(|p| p.as_str())
                    .map(PathBuf::from)
                    .collect::<Vec<_>>()
            };
            let r = match v["t"].as_str().unwrap_or("") {
                // A copied picture that nothing makes smaller, like a photo with a lot of grain.
                "grain" => {
                    let n = v["size"].as_u64().unwrap_or(64) as u32;
                    let mut x = 9u32;
                    let p = image::RgbImage::from_fn(n, n, |_, _| {
                        let mut b = [0u8; 3];
                        for c in &mut b {
                            x ^= x << 13;
                            x ^= x >> 17;
                            x ^= x << 5;
                            *c = x as u8
                        }
                        image::Rgb(b)
                    });
                    let mut o = std::io::Cursor::new(vec![]);
                    p.write_to(&mut o, image::ImageFormat::Png)?;
                    let l = o.get_ref().len();
                    let _ = tx.send(Event::Clip(Clip::Image(o.into_inner())));
                    json!(l)
                }
                "text" => {
                    let _ = tx.send(Event::Clip(Clip::Text(v["text"].as_str().unwrap_or("").into())));
                    Value::Null
                }
                "files" => {
                    let _ = tx.send(Event::Clip(Clip::Files(paths())));
                    Value::Null
                }
                "send" => {
                    let _ = tx.send(Event::Send(paths()));
                    Value::Null
                }
                "front" => {
                    let _ = tx.send(Event::Front(v["app"].clone()));
                    Value::Null
                }
                "media" => {
                    let _ = tx.send(Event::Media(v["media"].clone()));
                    Value::Null
                }
                "stop" => {
                    let _ = tx.send(Event::StopKey);
                    Value::Null
                }
                "woke" => {
                    let _ = tx.send(Event::Woke);
                    Value::Null
                }
                "notice" => {
                    let _ = tx.send(Event::Notice(v["notice"].clone()));
                    Value::Null
                }
                _ => {
                    let v = v.clone();
                    tokio::task::spawn_blocking(move || probe(v)).await?
                }
            };
            (200, "application/json", r.to_string().into_bytes())
        }
        "/events" => {
            c.write_all(b"HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-store\r\n\r\n")
                .await?;
            let mut r = e.listen();
            loop {
                match r.recv().await {
                    Ok(v) => c.write_all(format!("data: {v}\n\n").as_bytes()).await?,
                    Err(tokio::sync::broadcast::error::RecvError::Lagged(_)) => {}
                    Err(_) => return Ok(()),
                }
            }
        }
        p => match page(p) {
            Some((b, k)) => (200, k, b),
            None => (404, "text/plain", b"no".to_vec()),
        },
    };
    c.write_all(
        format!(
            "HTTP/1.1 {code} x\r\nContent-Type: {kind}\r\nContent-Security-Policy: {}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
            crate::WINDOW_MAY,
            body.len()
        )
        .as_bytes(),
    )
    .await?;
    c.write_all(&body).await?;
    c.flush().await?;
    Ok(())
}

/// The time on this computer, in millionths of a second.
fn clock() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_micros() as u64).unwrap_or(0)
}

/// A computer made of memory: remembers what the phone did to it.
pub struct Fake {
    pub home: PathBuf,
    pub log: Mutex<Vec<Value>>,
    pub cam: Option<Arc<dyn Cam>>,
    /// What lies where the phone aims: "fork" for two links with the aim right between them, "picture" for one nobody
    /// knows a link of.
    pub there: Mutex<(String, Option<(f64, f64)>)>,
}

impl Fake {
    fn note_(&self, mut v: Value) {
        v["us"] = json!(clock());
        self.log.lock().unwrap().push(v)
    }
}

impl Desk for Fake {
    fn name(&self) -> String {
        "Test PC".into()
    }

    fn cam(&self) -> Option<Arc<dyn Cam>> {
        self.cam.clone()
    }

    fn downloads(&self) -> PathBuf {
        self.home.join("Downloads")
    }

    fn input(&self, v: &[Input]) {
        for i in v {
            self.note_(json!({"input": format!("{i:?}")}))
        }
    }

    fn set_clip(&self, c: &Clip) -> Result<()> {
        self.note_(match c {
            Clip::Text(t) => json!({"clip": t}),
            Clip::Image(b) => json!({"image": b.len()}),
            Clip::Files(f) => json!({"files": f}),
        });
        Ok(())
    }

    fn places(&self) -> Vec<Value> {
        ["Desktop", "Downloads", "Pictures", "Documents"]
            .iter()
            .map(|n| json!({"name": n, "path": self.home.join(n), "kind": n.to_lowercase()}))
            .chain([json!({
                "name": "Local disk (C:)",
                "path": "/",
                "kind": "drive",
                "free": 120u64 << 30,
                "total": 476u64 << 30
            })])
            .collect()
    }

    fn trash(&self, p: &Path) -> Result<()> {
        let t = self.home.join("Bin");
        std::fs::create_dir_all(&t)?;
        std::fs::rename(p, t.join(p.file_name().unwrap()))?;
        Ok(())
    }

    fn open(&self, u: &str) -> Result<()> {
        self.note_(json!({"open": u}));
        Ok(())
    }

    fn reveal(&self, p: &Path) -> Result<()> {
        self.note_(json!({"reveal": p}));
        Ok(())
    }

    fn steering(&self, on: bool) {
        self.note_(json!({"steering": on}))
    }

    fn landed(&self, p: &[PathBuf], _: &Value) {
        self.note_(json!({"landed": p.len()}))
    }

    fn note(&self, k: &str, w: &str) {
        self.note_(json!({"note": k, "who": w}))
    }

    fn pop(&self, p: &crate::notices::Pop) {
        self.note_(json!({
            "pop": p.n,
            "title": p.title,
            "text": p.text,
            "app": p.app,
            "reply": p.reply,
            "quick": p.quick,
            "acts": p.acts,
            "code": p.code,
            "face": p.face.len(),
            "round": p.round,
            "pic": p.pic.len(),
            "sound": p.sound
        }))
    }

    fn unpop(&self, n: Option<u64>) {
        self.note_(json!({"unpop": n}))
    }

    fn locked(&self) -> bool {
        self.home.join("locked").exists()
    }

    fn set_code(&self, t: &str) -> Result<()> {
        self.note_(json!({"code": t}));
        Ok(())
    }

    fn act(&self, v: &Value) -> Result<Value> {
        self.note_(json!({"act": v["what"]}));
        Ok(json!({}))
    }

    fn aim(&self, on: bool) -> Result<Value> {
        self.note_(json!({"aim": on}));
        Ok(json!({
            "monitors": [
                {
                    "n": 0,
                    "w": 1920,
                    "h": 1080,
                    "scale": 1.0,
                    "marks": crate::marks::place(0, 1920, 1080)
                        .iter()
                        .map(|m| json!({"id": m.id, "x": m.x + m.unit, "y": m.y + m.unit, "s": m.unit * 6}))
                        .collect::<Vec<_>>()
                }
            ],
            "windows": self.windows()?
        }))
    }

    fn windows(&self) -> Result<Value> {
        Ok(json!([
            {"id": 1, "m": 0, "x": 100, "y": 80, "w": 900, "h": 700, "title": "Report.pdf - Reader", "app": "Reader"},
            {"id": 2, "m": 0, "x": 1040, "y": 60, "w": 800, "h": 900, "title": "Example Domain", "app": "Browser"}
        ]))
    }

    fn read(&self, v: &Value) -> Result<Value> {
        if v["window"] == 13 {
            anyhow::bail!("That app doesn't let its window be read or pictured")
        }
        Ok(json!({
            "text": "First line of the window\nCall 555 0100 before noon\nThird line",
            "how": if v["window"] == 12 { "seen" } else { "app" }
        }))
    }

    /// The rows of the browser window on the poster are links here, 36 pixels apart.
    fn near(&self, v: &Value) -> Result<Value> {
        self.note_(json!({"near": v}));
        let (x, y, r) =
            (v["x"].as_f64().unwrap_or(0.0), v["y"].as_f64().unwrap_or(0.0), v["r"].as_f64().unwrap_or(90.0));
        let base = json!({"kind": "page", "name": "Example Domain", "window": 2});
        {
            let mut t = self.there.lock().unwrap();
            if t.0 == "picture" {
                return Ok(json!({"spots": [], "maybe": v["all"] != true, "base": base}));
            }
            if t.0 == "moved" && v["all"] != true {
                return Ok(json!({
                    "spots": [
                        {
                            "kind": "link",
                            "url": "https://example.com/before",
                            "name": "The one before",
                            "box": [x - 100.0, y - 5.0, 200, 10],
                            "at": [x, y]
                        }
                    ],
                    "base": base
                }));
            }
            if t.0 == "fork" {
                let (fx, fy) = *t.1.get_or_insert((x, y));
                let l = [("upper", fy - 13.0), ("lower", fy + 3.0), ("below", fy + 60.0)].map(|(n, b)| {
                    json!({
                        "kind": "link",
                        "url": format!("https://example.com/{n}"),
                        "name": format!("The {n} one"),
                        "box": [fx - 150.0, b, 300, 10],
                        "at": [fx, b + 5.0]
                    })
                });
                return Ok(json!({"spots": l, "base": base}));
            }
        }
        let shut = x >= 960.0 && y > 760.0;
        let l: Vec<Value> = (0..if shut { 0 } else { 18 })
            .map(|n| (n, 1090, 200 + n * 36, 400 + (n * 71) % 280))
            .filter(|(_, a, b, w)| {
                ((*a as f64 - x).max(x - (*a + *w) as f64).max(0.0))
                    .hypot((*b as f64 - y).max(y - *b as f64 - 12.0).max(0.0))
                    <= r
            })
            .map(|(n, a, b, w)| {
                json!({
                    "kind": "link",
                    "url": format!("https://example.com/row{n}"),
                    "name": format!("Row {n}"),
                    "box": [a, b, w, 12],
                    "at": [a + 20, b + 6]
                })
            })
            .collect();
        Ok(json!({
            "spots": l,
            "base": if x >= 960.0 && y > 760.0 {
                json!({"kind": "shut", "name": "Vault", "window": 2})
            } else if x >= 1040.0 {
                json!({"kind": "page", "name": "Example Domain", "window": 2})
            } else {
                json!({"kind": "window", "name": "Reader", "window": 1})
            }
        }))
    }

    fn grab(&self, v: &Value) -> Result<Value> {
        self.note_(json!({"grab": v}));
        {
            let t = self.there.lock().unwrap();
            if t.0 == "moved" {
                return Ok(json!({
                    "title": "Example Domain",
                    "app": "Browser",
                    "window": 11,
                    "items": [
                        {
                            "kind": "link",
                            "url": "https://example.com/now",
                            "name": "The one there now",
                            "box": [0, 0, 9, 9],
                            "far": 0
                        },
                        {"kind": "page", "url": "https://example.com/", "name": "Example Domain"}
                    ]
                }));
            }
            if let ("fork", Some((_, fy)), Some(y)) = (t.0.as_str(), t.1, v["y"].as_f64()) {
                let n = if y < fy {
                    "upper"
                } else if y < fy + 30.0 {
                    "lower"
                } else {
                    "below"
                };
                return Ok(json!({
                    "title": "Example Domain",
                    "app": "Browser",
                    "window": 11,
                    "items": [
                        {
                            "kind": "link",
                            "url": format!("https://example.com/{n}"),
                            "name": format!("The {n} one"),
                            "box": [0, 0, 9, 9],
                            "far": 0
                        },
                        {"kind": "page", "url": "https://example.com/", "name": "Example Domain"}
                    ]
                }));
            }
        }
        if let (Some(x), Some(y)) = (v["x"].as_f64(), v["y"].as_f64()) {
            if x == 1110.0 && y >= 206.0 && (y - 206.0) % 36.0 == 0.0 {
                let n = (y - 206.0) / 36.0;
                return Ok(json!({
                    "title": "Example Domain",
                    "app": "Browser",
                    "window": 11,
                    "items": [
                        {
                            "kind": "link",
                            "url": "https://example.com/other",
                            "name": "Another link nearby",
                            "box": [1090, y - 42.0, 160, 12],
                            "far": 0
                        },
                        {
                            "kind": "link",
                            "url": format!("https://example.com/row{n}"),
                            "name": format!("Row {n}"),
                            "box": [1090, y - 6.0, 400, 12],
                            "far": 0
                        },
                        {"kind": "page", "url": "https://example.com/", "name": "Example Domain"}
                    ]
                }));
            }
        }
        if v["x"].as_f64().unwrap_or(0.0) >= 960.0 && v["y"].as_f64().unwrap_or(0.0) > 760.0 {
            return Ok(json!({"title": "Secrets", "app": "Vault", "window": 13, "shut": true, "items": []}));
        }
        if v["x"].as_f64().unwrap_or(0.0) < 960.0 {
            Ok(json!({
                "title": "Report.pdf - Reader",
                "app": "Reader",
                "window": 12,
                "items": [{"kind": "file", "path": self.home.join("Documents/Report.pdf"), "name": "Report.pdf"}]
            }))
        } else {
            Ok(json!({
                "title": "Example Domain",
                "app": "Browser",
                "window": 11,
                "items": [
                    {
                        "kind": "link",
                        "url": "https://example.com/more",
                        "name": "More information",
                        "box": [900, 400, 160, 20],
                        "far": 0
                    },
                    {
                        "kind": "link",
                        "url": "https://example.com/other",
                        "name": "Another link nearby",
                        "box": [900, 440, 160, 20],
                        "far": 24
                    },
                    {"kind": "page", "url": "https://example.com/", "name": "Example Domain"}
                ]
            }))
        }
    }

    fn folder_at(&self, _: &Value) -> Option<PathBuf> {
        Some(self.home.join("Desktop"))
    }

    fn shot(&self, _: &Value) -> Result<(Value, Vec<u8>)> {
        let i = image::RgbImage::from_fn(1280, 720, |x, y| image::Rgb([(x / 5) as u8, (y / 3) as u8, 90]));
        let mut o = std::io::Cursor::new(vec![]);
        i.write_with_encoder(image::codecs::jpeg::JpegEncoder::new_with_quality(&mut o, 70))?;
        Ok((json!({"m": 0, "count": 1, "w": 1920, "h": 1080, "windows": self.windows()?}), o.into_inner()))
    }
}

/// The pretend monitor as a picture, markers and all, to hang on the wall in front of a pretend phone. With a code, the
/// pairing window.
fn poster(p: &Path, code: Option<&str>) -> Result<()> {
    let mut i =
        image::RgbImage::from_fn(1920, 1080, |x, y| image::Rgb([40 + (x / 30) as u8, 60 + (y / 20) as u8, 120]));
    let mut fill = |x0: i32, y0: i32, w: i32, h: i32, c: [u8; 3]| {
        for y in y0..y0 + h {
            for x in x0..x0 + w {
                if x >= 0 && y >= 0 && x < 1920 && y < 1080 {
                    i.put_pixel(x as u32, y as u32, image::Rgb(c))
                }
            }
        }
    };
    fill(100, 80, 900, 700, [235, 235, 240]);
    fill(1040, 60, 800, 900, [250, 250, 250]);
    for n in 0..18 {
        fill(150, 160 + n * 32, 500 + (n * 97) % 300, 10, [90, 90, 100]);
        fill(1090, 200 + n * 36, 400 + (n * 71) % 280, 12, [70, 80, 120])
    }
    if let Some(c) = code {
        let (n, q) = crate::pair::picture(c)?;
        let u = 1000 / n as i32;
        let s = u * n as i32;
        let (x, y) = ((1920 - s) / 2, (1080 - s) / 2);
        fill(x - 40, y - 40, s + 80, s + 80, [255; 3]);
        for (k, dark) in q.iter().enumerate() {
            if *dark {
                fill(x + (k % n) as i32 * u, y + (k / n) as i32 * u, u, u, [0; 3])
            }
        }
    } else {
        for m in crate::marks::place(0, 1920, 1080) {
            for y in 0..8 {
                for x in 0..8 {
                    fill(
                        m.x + x * m.unit,
                        m.y + y * m.unit,
                        m.unit,
                        m.unit,
                        if crate::marks::light(m.id, x as usize, y as usize) { [255; 3] } else { [0; 3] },
                    )
                }
            }
        }
    }
    i.save(p)?;
    Ok(())
}

/// The whole PC side without Windows.
pub async fn fake(
    dir: &Path,
    port: u16,
    page: fn(&str) -> Option<(Vec<u8>, &'static str)>,
    cam: impl FnOnce(UnboundedSender<Event>) -> Option<Arc<dyn Cam>>,
) -> Result<()> {
    let home = dir.join("home");
    for d in ["Desktop", "Downloads", "Pictures", "Documents"] {
        std::fs::create_dir_all(home.join(d))?;
    }
    let (tx, rx) = tokio::sync::mpsc::unbounded_channel();
    let f = Arc::new(Fake { home, log: Default::default(), cam: cam(tx.clone()), there: Default::default() });
    let e = Engine::start(&dir.join("state"), f.clone(), rx)?;
    serve(
        port,
        e,
        tx,
        page,
        Arc::new(move |v| {
            if v["t"] == "now" {
                return json!(clock());
            }
            if let Some(t) = v["there"].as_str() {
                *f.there.lock().unwrap() = (t.into(), None);
                return json!(true);
            }
            if let Some(p) = v["poster"].as_str() {
                return json!(poster(Path::new(p), v["code"].as_str()).is_ok());
            }
            if let Some(p) = v["inside"].as_str() {
                fn go(d: &Path, at: &str, o: &mut Vec<String>) {
                    for e in std::fs::read_dir(d).into_iter().flatten().flatten() {
                        let n = format!("{at}{}", e.file_name().to_string_lossy());
                        if e.path().is_dir() {
                            o.push(format!("{n}/"));
                            go(&e.path(), &format!("{n}/"), o)
                        } else {
                            o.push(n)
                        }
                    }
                }
                let mut o = vec![];
                go(Path::new(p), "", &mut o);
                o.sort();
                return json!(o);
            }
            if let Some(p) = v["hash"].as_str() {
                return std::fs::read(p)
                    .map(|b| json!(crate::id::sha256(&b).iter().map(|x| format!("{x:02x}")).collect::<String>()))
                    .unwrap_or(Value::Null);
            }
            let mut l = f.log.lock().unwrap();
            let r = Value::Array(l.clone());
            if v["clear"] == true {
                l.clear()
            }
            r
        }),
    )
    .await
}
