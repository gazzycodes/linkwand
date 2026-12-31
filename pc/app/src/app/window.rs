//! The app's own window: one web page that comes from the program itself and can't go anywhere else.
use super::Ask;
use anyhow::Result;
use linkwand_cam::Room;
use serde_json::{json, Value};
use std::sync::{Arc, OnceLock};
use std::time::{Duration, Instant};
use tao::{
    dpi::{LogicalSize, PhysicalPosition, PhysicalSize},
    event_loop::{EventLoopProxy, EventLoopWindowTarget},
    platform::windows::WindowExtWindows,
    window::{Icon, Theme, Window, WindowBuilder},
};
use tokio::sync::broadcast;
use wry::{DragDropEvent, WebContext, WebView, WebViewBuilder};

macro_rules! files {
    ($($name:literal)*) => { &[$(($name, include_bytes!(concat!("../../ui/", $name)))),*] };
}

/// The page and everything it loads. They are part of the program: nothing is read from the disk.
const FILES: &[(&str, &[u8])] = files![
    "index.html" "app.css" "cam.css" "notices.css"
    "icons.js" "cam.js" "notices.js" "base.js" "pages.js" "pair.js" "home.js" "drag.js" "light.js" "moves.js"
    "clipboard.js" "allow.js" "browse.js" "photos.js" "files.js" "settings.js" "guide.js" "start.js"
];

/// Here so that the window can load its preview like any other file.
pub static ROOM: OnceLock<Arc<Room>> = OnceLock::new();

pub fn page(p: &str) -> Option<(Vec<u8>, &'static str)> {
    let p = p.split('?').next().unwrap_or(p);
    if let Some(file) = ROOM.get().and_then(|r| r.file(p)) {
        return Some(file);
    }
    let name = if p == "/" { "index.html" } else { p.strip_prefix('/')? };
    let (_, bytes) = FILES.iter().find(|(n, _)| *n == name)?;
    let kind = match name.rsplit('.').next() {
        Some("html") => "text/html; charset=utf-8",
        Some("css") => "text/css; charset=utf-8",
        _ => "text/javascript; charset=utf-8",
    };
    Some((bytes.to_vec(), kind))
}

/// Opens the window, or brings it to the front when it is open.
pub fn open(
    target: &EventLoopWindowTarget<Ask>,
    win: &mut Option<(Window, WebView)>,
    ctx: &mut WebContext,
    px: &EventLoopProxy<Ask>,
) -> Result<()> {
    if let Some((w, _)) = win {
        w.set_minimized(false);
        w.set_visible(true);
        w.set_focus();
        return Ok(());
    }
    let ico = image::load_from_memory(include_bytes!("../../art/icon-256.png"))?.to_rgba8();
    let (a, b) = ico.dimensions();
    let w = WindowBuilder::new()
        .with_title("LinkWand")
        .with_inner_size(LogicalSize::new(1060.0, 740.0))
        .with_min_inner_size(LogicalSize::new(460.0, 420.0))
        .with_theme(Some(Theme::Dark))
        .with_visible(false)
        .with_window_icon(Icon::from_rgba(ico.into_raw(), a, b).ok())
        .build(target)?;
    if let Some(m) = w.current_monitor() {
        let (s, o) = (m.size(), w.outer_size());
        let fit = PhysicalSize::new(o.width.min(s.width * 94 / 100), o.height.min(s.height * 88 / 100));
        if fit != o {
            w.set_inner_size(fit)
        }
        w.set_outer_position(PhysicalPosition::new(
            m.position().x + (s.width.saturating_sub(fit.width) / 2) as i32,
            m.position().y + (s.height.saturating_sub(fit.height) / 3) as i32,
        ));
    }
    let (p, q) = (px.clone(), px.clone());
    let last = std::cell::Cell::new((0, 0, Instant::now()));
    let v = WebViewBuilder::new_with_web_context(ctx)
        .with_background_color((7, 13, 10, 255))
        .with_devtools(cfg!(feature = "lab"))
        .with_hotkeys_zoom(true)
        .with_custom_protocol("app".into(), |_, r| {
            let (b, k, c) = match page(r.uri().path()) {
                Some((b, k)) => (b, k, 200),
                None => (b"no".to_vec(), "text/plain", 404),
            };
            wry::http::Response::builder()
                .status(c)
                .header("Content-Type", k)
                .header("Cache-Control", "no-store")
                .header("Content-Security-Policy", linkwand_core::WINDOW_MAY)
                .body(b.into())
                .unwrap()
        })
        // The page is the app's own and nothing else can ever load in its place.
        .with_navigation_handler(|u| {
            u.starts_with("app://") || u.starts_with("http://app.") || u.starts_with("https://app.")
        })
        .with_new_window_req_handler(|_, _| wry::NewWindowResponse::Deny)
        .with_ipc_handler(move |r| {
            let _ = p.send_event(Ask::Ui(r.body().clone()));
        })
        .with_drag_drop_handler(move |e| {
            // The page knows which folder of the phone is open, so it decides where things go.
            let say = |v: Value| {
                let _ = q.send_event(Ask::Drag(v));
            };
            match e {
                DragDropEvent::Enter { position: (x, y), paths } => {
                    last.set((x, y, Instant::now()));
                    say(json!({"t": "drag", "on": true, "x": x, "y": y, "n": paths.len()}))
                }
                DragDropEvent::Leave => say(json!({"t": "drag", "on": false})),
                DragDropEvent::Over { position: (x, y) } => {
                    let (a, b, t) = last.get();
                    if (x - a).abs() + (y - b).abs() > 4 && t.elapsed() > Duration::from_millis(30) {
                        last.set((x, y, Instant::now()));
                        say(json!({"t": "drag", "on": true, "x": x, "y": y}))
                    }
                }
                DragDropEvent::Drop { paths, position: (x, y) } => {
                    say(json!({"t": "dropped", "paths": paths, "x": x, "y": y}))
                }
                _ => {}
            }
            true
        })
        .with_url("app://linkwand/")
        .build(&w)?;
    w.set_visible(true);
    w.set_focus();
    let _ = w.hwnd();
    *win = Some((w, v));
    Ok(())
}

/// Passes on to the page what the engine reports, at most a few times a second.
pub async fn report(p: EventLoopProxy<Ask>, mut r: broadcast::Receiver<Value>) {
    loop {
        let mut changed = false;
        let v = match r.recv().await {
            Ok(v) => v,
            Err(broadcast::error::RecvError::Lagged(_)) => json!({"t": "changed"}),
            Err(_) => return,
        };
        let mut out = vec![];
        let mut take = |v: Value| {
            if v["t"] == "changed" {
                changed = true
            } else if v["t"] != "log" {
                out.push(v)
            }
        };
        take(v);
        tokio::time::sleep(Duration::from_millis(40)).await;
        while let Ok(v) = r.try_recv() {
            take(v)
        }
        if changed {
            out.push(json!({"t": "changed"}))
        }
        let mut js = String::new();
        for v in &out {
            js += &format!("window.__ev&&__ev({v});")
        }
        if !js.is_empty() {
            let _ = p.send_event(Ask::Js(js));
        }
        if changed {
            let _ = p.send_event(Ask::Tray);
        }
    }
}
