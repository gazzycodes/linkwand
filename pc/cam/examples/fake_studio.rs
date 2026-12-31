//! `cargo run -p linkwand-cam --features lab --example fake_studio -- <folder> <port>`: the whole PC side without
//! Windows, webcam included. Its window is at `http://127.0.0.1:<port>`.
use linkwand_cam::lab::{Memory, SoftEyes};
use linkwand_cam::{Eyes, Parts, Room};
use linkwand_core::cam::Cam;
use linkwand_core::desk::Event;
use std::path::{Path, PathBuf};
use std::sync::{Arc, OnceLock};

static ROOM: OnceLock<Arc<Room>> = OnceLock::new();

fn page(address: &str) -> Option<(Vec<u8>, &'static str)> {
    let path = address.split('?').next()?;
    if let Some(file) = ROOM.get().and_then(|r| r.file(path)) {
        return Some(file);
    }
    let path = if path == "/" { "/index.html" } else { path };
    if path.contains("..") {
        return None;
    }
    let folder = std::env::var("LINKWAND_UI").unwrap_or(concat!(env!("CARGO_MANIFEST_DIR"), "/../app/ui").into());
    let bytes = std::fs::read(Path::new(&folder).join(&path[1..])).ok()?;
    let kind = match path.rsplit('.').next() {
        Some("html") => "text/html; charset=utf-8",
        Some("js") => "text/javascript",
        Some("css") => "text/css",
        _ => "application/octet-stream",
    };
    Some((bytes, kind))
}

fn eyes() -> anyhow::Result<Box<dyn Eyes>> {
    let record = std::env::var_os("LINKWAND_RECORD").map(PathBuf::from);
    Ok(Box::new(SoftEyes::new(record)?))
}

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    let args: Vec<String> = std::env::args().collect();
    let folder = Path::new(&args[1]);
    let cam = |tx: tokio::sync::mpsc::UnboundedSender<Event>| {
        let other = tx.clone();
        let show = Arc::new(Memory::default());
        let parts = Parts {
            folder: folder.join("studio"),
            speakers: show.cable.clone(),
            show,
            eyes: Box::new(eyes),
            window: Box::new(move |v| drop(tx.send(Event::CamWindow(v)))),
            phones: Box::new(move |v| drop(other.send(Event::CamPhones(v)))),
        };
        let room = Room::open(parts);
        let _ = ROOM.set(room.clone());
        Some(room as Arc<dyn Cam>)
    };
    linkwand_core::lab::fake(folder, args[2].parse()?, page, cam).await
}
