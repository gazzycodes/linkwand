//! Only in test builds: a small local web server that shows the window's page and lets tests drive the engine.
use crate::{desk::{Clip, Desk, Event}, engine::Engine, input::Input};
use anyhow::Result;
use serde_json::{json, Value};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use tokio::{io::{AsyncBufReadExt, AsyncReadExt, AsyncWriteExt, BufReader}, net::{TcpListener, TcpStream}, sync::mpsc::UnboundedSender};

pub async fn serve(port: u16, e: Arc<Engine>, tx: UnboundedSender<Event>, page: fn(&str) -> Option<(Vec<u8>, &'static str)>, probe: Arc<dyn Fn(Value) -> Value + Send + Sync>) -> Result<()> {
    let l = TcpListener::bind(("127.0.0.1", port)).await?;
    loop { let (c, _) = l.accept().await?; let (e, tx, probe) = (e.clone(), tx.clone(), probe.clone()); tokio::spawn(async move { let _ = one(c, e, tx, page, probe).await; }); }
}

async fn one(c: TcpStream, e: Arc<Engine>, tx: UnboundedSender<Event>, page: fn(&str) -> Option<(Vec<u8>, &'static str)>, probe: Arc<dyn Fn(Value) -> Value + Send + Sync>) -> Result<()> {
    let mut c = BufReader::new(c); let mut line = String::new(); c.read_line(&mut line).await?;
    let path = line.split(' ').nth(1).unwrap_or("/").to_string(); let mut len = 0usize;
    loop { let mut h = String::new(); if c.read_line(&mut h).await? <= 2 { break } if let Some(v) = h.to_lowercase().strip_prefix("content-length:") { len = v.trim().parse()? } }
    let mut b = vec![0; len]; c.read_exact(&mut b).await?; let v: Value = serde_json::from_slice(&b).unwrap_or(Value::Null);
    let (code, kind, body) = match path.as_str() {
        "/do" => match e.ui(v).await { Ok(v) => (200, "application/json", v.to_string().into_bytes()), Err(x) => (400, "application/json", json!({"err": format!("{x:#}")}).to_string().into_bytes()) },
        "/fake" => {
            let paths = || v["paths"].as_array().into_iter().flatten().filter_map(|p| p.as_str()).map(PathBuf::from).collect::<Vec<_>>();
            let r = match v["t"].as_str().unwrap_or("") { "text" => { let _ = tx.send(Event::Clip(Clip::Text(v["text"].as_str().unwrap_or("").into()))); Value::Null } "files" => { let _ = tx.send(Event::Clip(Clip::Files(paths()))); Value::Null } "send" => { let _ = tx.send(Event::Send(paths())); Value::Null } "front" => { let _ = tx.send(Event::Front(v["app"].clone())); Value::Null } "media" => { let _ = tx.send(Event::Media(v["media"].clone())); Value::Null } "stop" => { let _ = tx.send(Event::StopKey); Value::Null } "woke" => { let _ = tx.send(Event::Woke); Value::Null } _ => { let v = v.clone(); tokio::task::spawn_blocking(move || probe(v)).await? } };
            (200, "application/json", r.to_string().into_bytes())
        }
        "/events" => {
            c.write_all(b"HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-store\r\n\r\n").await?; let mut r = e.listen();
            loop { match r.recv().await { Ok(v) => c.write_all(format!("data: {v}\n\n").as_bytes()).await?, Err(tokio::sync::broadcast::error::RecvError::Lagged(_)) => {} Err(_) => return Ok(()) } }
        }
        p => match page(p) { Some((b, k)) => (200, k, b), None => (404, "text/plain", b"no".to_vec()) },
    };
    c.write_all(format!("HTTP/1.1 {code} x\r\nContent-Type: {kind}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", body.len()).as_bytes()).await?; c.write_all(&body).await?; c.flush().await?; Ok(())
}

/// A computer made of memory: remembers what the phone did to it.
pub struct Fake { pub home: PathBuf, pub log: Mutex<Vec<Value>> }
impl Fake { fn note_(&self, v: Value) { self.log.lock().unwrap().push(v) } }
impl Desk for Fake {
    fn name(&self) -> String { "Test PC".into() }
    fn downloads(&self) -> PathBuf { self.home.join("Downloads") }
    fn input(&self, v: &[Input]) { for i in v { self.note_(json!({"input": format!("{i:?}")})) } }
    fn set_clip(&self, c: &Clip) -> Result<()> { self.note_(match c { Clip::Text(t) => json!({"clip": t}), Clip::Image(b) => json!({"image": b.len()}), Clip::Files(f) => json!({"files": f}) }); Ok(()) }
    fn places(&self) -> Vec<Value> { ["Desktop", "Downloads", "Pictures", "Documents"].iter().map(|n| json!({"name": n, "path": self.home.join(n), "kind": n.to_lowercase()})).chain([json!({"name": "Local disk (C:)", "path": "/", "kind": "drive", "free": 120u64 << 30, "total": 476u64 << 30})]).collect() }
    fn trash(&self, p: &Path) -> Result<()> { let t = self.home.join("Bin"); std::fs::create_dir_all(&t)?; std::fs::rename(p, t.join(p.file_name().unwrap()))?; Ok(()) }
    fn open(&self, u: &str) -> Result<()> { self.note_(json!({"open": u})); Ok(()) }
    fn reveal(&self, p: &Path) -> Result<()> { self.note_(json!({"reveal": p})); Ok(()) }
    fn steering(&self, on: bool) { self.note_(json!({"steering": on})) }
    fn landed(&self, p: &[PathBuf], _: &Value) { self.note_(json!({"landed": p.len()})) }
    fn note(&self, k: &str, w: &str) { self.note_(json!({"note": k, "who": w})) }
    fn act(&self, v: &Value) -> Result<Value> { self.note_(json!({"act": v["what"]})); Ok(json!({})) }
    fn aim(&self, on: bool) -> Result<Value> { self.note_(json!({"aim": on})); Ok(json!({"monitors": [{"n": 0, "w": 1920, "h": 1080, "scale": 1.0, "marks": []}], "windows": self.windows()?})) }
    fn windows(&self) -> Result<Value> { Ok(json!([{"id": 1, "m": 0, "x": 100, "y": 80, "w": 900, "h": 700, "title": "Report.pdf - Reader", "app": "Reader"}, {"id": 2, "m": 0, "x": 1040, "y": 60, "w": 800, "h": 900, "title": "Example Domain", "app": "Browser"}])) }
    fn grab(&self, v: &Value) -> Result<Value> { self.note_(json!({"grab": v})); if v["x"].as_f64().unwrap_or(0.0) < 0.5 { Ok(json!({"title": "Report.pdf - Reader", "app": "Reader", "items": [{"kind": "file", "path": self.home.join("Documents/Report.pdf"), "name": "Report.pdf"}]})) } else { Ok(json!({"title": "Example Domain", "app": "Browser", "items": [{"kind": "page", "url": "https://example.com/", "name": "Example Domain"}]})) } }
    fn folder_at(&self, _: &Value) -> Option<PathBuf> { Some(self.home.join("Desktop")) }
    fn shot(&self, _: &Value) -> Result<(Value, Vec<u8>)> { let i = image::RgbImage::from_fn(1280, 720, |x, y| image::Rgb([(x / 5) as u8, (y / 3) as u8, 90])); let mut o = std::io::Cursor::new(vec![]); i.write_with_encoder(image::codecs::jpeg::JpegEncoder::new_with_quality(&mut o, 70))?; Ok((json!({"m": 0, "w": 1920, "h": 1080}), o.into_inner())) }
}

/// The whole PC side without Windows.
pub async fn fake(dir: &Path, port: u16, page: fn(&str) -> Option<(Vec<u8>, &'static str)>) -> Result<()> {
    let home = dir.join("home"); for d in ["Desktop", "Downloads", "Pictures", "Documents"] { std::fs::create_dir_all(home.join(d))?; }
    let f = Arc::new(Fake { home, log: Default::default() }); let (tx, rx) = tokio::sync::mpsc::unbounded_channel();
    let e = Engine::start(&dir.join("state"), f.clone(), rx)?;
    serve(port, e, tx, page, Arc::new(move |v| { let mut l = f.log.lock().unwrap(); let r = Value::Array(l.clone()); if v["clear"] == true { l.clear() } r })).await
}
