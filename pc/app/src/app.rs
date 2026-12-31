//! Starts the app and holds it together: the engine on its own threads, the window and the icon on this one.
mod dialogs;
#[cfg(feature = "lab")]
mod lab;
mod pipe;
mod running;
mod tray;
mod window;

use crate::win::{self, setup};
use anyhow::Result;
use linkwand_core::{desk::Event as DeskEvent, engine::Engine};
use serde_json::{json, Value};
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tao::{event_loop::EventLoopBuilder, platform::windows::EventLoopBuilderExtWindows};

pub use pipe::{pipe_of, tell};

/// What the threads around the event loop want of it. Only the event loop may touch the window and the icon.
#[derive(Debug)]
pub enum Ask {
    /// The page asks for something. The answer goes back to it with the number that came along.
    Ui(String),
    /// Runs in the page.
    Js(String),
    /// Opens the window, on this page if one is named.
    Show(&'static str),
    /// Brings the icon beside the clock up to date.
    Tray,
    Quit,
    /// Something happened that a person may want to hear of: what, and the words that belong to it.
    Tell(String, String),
    Send(Vec<PathBuf>),
    /// Files are being dragged over the window.
    Drag(Value),
    #[cfg(feature = "lab")]
    Menu,
    #[cfg(feature = "lab")]
    Read(String, std::sync::mpsc::Sender<String>),
}

pub fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let has = |a: &str| args.iter().any(|x| x == a);
    std::panic::set_hook(Box::new(|i| {
        let _ = std::fs::create_dir_all(setup::data());
        let _ = std::fs::write(
            setup::data().join("last-problem.txt"),
            format!("LinkWand {}\n{i}\n", env!("CARGO_PKG_VERSION")),
        );
    }));
    if let Some(i) = args.iter().position(|a| a == "--camera") {
        std::process::exit(win::cam::as_administrator(args.get(i + 1).map_or("", |w| w)).is_err() as i32)
    }
    if has("--uninstall") {
        pipe::tell_running(&json!({"quit": true}));
        std::thread::sleep(Duration::from_millis(800));
        setup::uninstall();
        if !has("--quiet") {
            dialogs::message("LinkWand is gone from this PC. Files you received are still where you saved them.")
        }
        return;
    }
    if let Some(i) = args.iter().position(|a| a == "--send") {
        let paths: Vec<&String> = args[i + 1..].iter().collect();
        if pipe::tell_running(&json!({"send": paths})) {
            return;
        }
        // Not running yet: start, then send.
        let _ = std::process::Command::new(setup::installed()).arg("--quiet").spawn();
        for _ in 0..40 {
            std::thread::sleep(Duration::from_millis(250));
            if pipe::tell_running(&json!({"send": paths})) {
                return;
            }
        }
        return;
    }
    if !has("--portable") && !setup::is_installed_copy() {
        // Opened from Downloads: move in properly, replace an older version, and go on from there.
        if pipe::tell_running(&json!({"quit": true})) {
            std::thread::sleep(Duration::from_millis(700))
        }
        match setup::install() {
            Ok(p) => {
                let _ = std::process::Command::new(p).args(args.iter()).spawn();
                return;
            }
            Err(e) => {
                dialogs::message(&format!("LinkWand couldn't be set up: {e:#}"));
                return;
            }
        }
    }
    if pipe::tell_running(&json!({"show": true})) {
        return;
    }
    if let Err(e) = run(&args) {
        dialogs::message(&format!("LinkWand couldn't start: {e:#}"))
    }
}

fn run(args: &[String]) -> Result<()> {
    let quiet = args.iter().any(|a| a == "--quiet");
    let ev = EventLoopBuilder::<Ask>::with_user_event().with_any_thread(false).build();
    let px = ev.create_proxy();
    let rt = tokio::runtime::Builder::new_multi_thread().worker_threads(4).enable_all().build()?;
    let (tx, rx) = tokio::sync::mpsc::unbounded_channel::<DeskEvent>();
    let p = Mutex::new(px.clone());
    let desk = Arc::new(win::Windows {
        tell: Box::new(move |k, w| {
            let _ = p.lock().unwrap().send_event(Ask::Tell(k.into(), w.into()));
        }),
        glow: Mutex::new(true),
        cam: win::cam::open(tx.clone()),
    });
    if let Some(room) = &desk.cam {
        let _ = window::ROOM.set(room.clone());
    }
    if setup::is_installed_copy() || std::env::var_os("LINKWAND_BEFORE").is_some() {
        win::before::adopt()?
    }
    let eng = {
        let _g = rt.enter();
        Engine::start(&setup::data(), desk.clone(), rx)?
    };
    *desk.glow.lock().unwrap() = eng.settings().glow;
    win::clip::watch(tx.clone());
    win::front::watch(tx.clone());
    win::pops::watch(tx.clone());
    if setup::is_installed_copy() {
        let _ = setup::autostart(eng.settings().start);
        win::cam::prepare();
        std::thread::spawn(win::before::clear);
    }

    rt.spawn(pipe::listen(px.clone()));
    rt.spawn(window::report(px.clone(), eng.listen()));
    #[cfg(feature = "lab")]
    if let Some(port) =
        args.iter().position(|a| a == "--lab").and_then(|i| args.get(i + 1)).and_then(|p| p.parse().ok())
    {
        let (e, t, p) = (eng.clone(), tx.clone(), px.clone());
        rt.spawn(async move {
            let answer = Arc::new(move |v: Value| lab::answer(&v, &p));
            let _ = linkwand_core::lab::serve(port, e, t, window::page, answer).await;
        });
    }

    let tray = tray::Tray::new(&px, &eng, rt.handle())?;
    tray::watch_taskbar(px.clone());
    if !quiet {
        let _ = px.send_event(Ask::Show(""));
    }
    let mut app = running::Running::new(eng, desk, rt, px, tray);
    ev.run(move |e, target, flow| app.on(e, target, flow))
}
