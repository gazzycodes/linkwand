//! The window, the icon beside the clock, and what holds them together.
use crate::win::{self, setup, shell};
use anyhow::Result;
use linkwand_cam::Room;
use linkwand_core::{desk::Event as DeskEvent, engine::Engine};
use serde_json::{json, Value};
use std::path::PathBuf;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};
use tao::{
    dpi::{LogicalSize, PhysicalPosition, PhysicalSize},
    event::{Event, WindowEvent},
    event_loop::{ControlFlow, EventLoopBuilder, EventLoopProxy, EventLoopWindowTarget},
    platform::windows::{EventLoopBuilderExtWindows, WindowExtWindows},
    window::{Icon, Theme, Window, WindowBuilder},
};
use tray_icon::{
    menu::{CheckMenuItem, Menu, MenuEvent, MenuItem, PredefinedMenuItem},
    MouseButton, MouseButtonState, TrayIcon, TrayIconBuilder, TrayIconEvent,
};
use wry::{DragDropEvent, WebContext, WebView, WebViewBuilder};

#[derive(Debug)]
enum Ask {
    Ui(String),
    Js(String),
    Show(&'static str),
    Tray,
    Quit,
    Tell(String, String),
    Send(Vec<PathBuf>),
    Drag(Value),
    #[cfg(feature = "lab")]
    Menu,
    #[cfg(feature = "lab")]
    Read(String, std::sync::mpsc::Sender<String>),
}

fn pipe() -> String {
    pipe_of("linkwand", &setup::data())
}

pub fn pipe_of(name: &str, d: &std::path::Path) -> String {
    let h = linkwand_core::id::sha256(d.to_string_lossy().to_lowercase().as_bytes());
    format!(r"\\.\pipe\{name}-{}", h[..8].iter().map(|b| format!("{b:02x}")).collect::<String>())
}

/// Here so that the window can load its preview like any other file.
static ROOM: OnceLock<Arc<Room>> = OnceLock::new();

pub fn page(p: &str) -> Option<(Vec<u8>, &'static str)> {
    let p = p.split('?').next().unwrap_or(p);
    if let Some(file) = ROOM.get().and_then(|r| r.file(p)) {
        return Some(file);
    }
    Some(match p {
        "/" | "/index.html" => (include_bytes!("../ui/index.html").to_vec(), "text/html; charset=utf-8"),
        "/app.css" => (include_bytes!("../ui/app.css").to_vec(), "text/css; charset=utf-8"),
        "/app.js" => (include_bytes!("../ui/app.js").to_vec(), "text/javascript; charset=utf-8"),
        "/cam.js" => (include_bytes!("../ui/cam.js").to_vec(), "text/javascript; charset=utf-8"),
        "/cam.css" => (include_bytes!("../ui/cam.css").to_vec(), "text/css; charset=utf-8"),
        "/notices.js" => (include_bytes!("../ui/notices.js").to_vec(), "text/javascript; charset=utf-8"),
        "/notices.css" => (include_bytes!("../ui/notices.css").to_vec(), "text/css; charset=utf-8"),
        "/icons.js" => (include_bytes!("../ui/icons.js").to_vec(), "text/javascript; charset=utf-8"),
        _ => return None,
    })
}

/// Hands a message to the copy that already runs. False when there is none.
fn tell_running(v: &Value) -> bool {
    tell(&pipe(), v)
}

pub fn tell(pipe: &str, v: &Value) -> bool {
    use std::io::Write;
    for _ in 0..10 {
        match std::fs::OpenOptions::new().write(true).open(pipe) {
            Ok(mut f) => return f.write_all(v.to_string().as_bytes()).is_ok(),
            Err(e) if e.raw_os_error() == Some(231) => std::thread::sleep(Duration::from_millis(60)),
            Err(_) => return false,
        }
    }
    false
}

fn message(text: &str) {
    use windows::{
        core::{w, HSTRING},
        Win32::UI::WindowsAndMessaging::*,
    };
    unsafe {
        MessageBoxW(None, &HSTRING::from(text), w!("LinkWand"), MB_OK | MB_ICONINFORMATION);
    }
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
        tell_running(&json!({"quit": true}));
        std::thread::sleep(Duration::from_millis(800));
        setup::uninstall();
        if !has("--quiet") {
            message("LinkWand is gone from this PC. Files you received are still where you saved them.")
        }
        return;
    }
    if let Some(i) = args.iter().position(|a| a == "--send") {
        let paths: Vec<&String> = args[i + 1..].iter().collect();
        if tell_running(&json!({"send": paths})) {
            return;
        }
        // Not running yet: start, then send.
        let _ = std::process::Command::new(setup::installed()).arg("--quiet").spawn();
        for _ in 0..40 {
            std::thread::sleep(Duration::from_millis(250));
            if tell_running(&json!({"send": paths})) {
                return;
            }
        }
        return;
    }
    if !has("--portable") && !setup::is_installed_copy() {
        // Opened from Downloads: move in properly, replace an older version, and go on from there.
        if tell_running(&json!({"quit": true})) {
            std::thread::sleep(Duration::from_millis(700))
        }
        match setup::install() {
            Ok(p) => {
                let _ = std::process::Command::new(p).args(args.iter()).spawn();
                return;
            }
            Err(e) => {
                message(&format!("LinkWand couldn't be set up: {e:#}"));
                return;
            }
        }
    }
    if tell_running(&json!({"show": true})) {
        return;
    }
    if let Err(e) = run(&args) {
        message(&format!("LinkWand couldn't start: {e:#}"))
    }
}

fn run(args: &[String]) -> Result<()> {
    let quiet = args.iter().any(|a| a == "--quiet");
    let started = Instant::now();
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
        let _ = ROOM.set(room.clone());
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

    // Another start of the program, or "Send to", talks to this one here. Only this Windows user can write to it.
    {
        let (p, me) = (px.clone(), pipe());
        rt.spawn(async move {
            use tokio::{io::AsyncReadExt, net::windows::named_pipe::ServerOptions};
            let mut first = true;
            loop {
                let Ok(mut s) = ServerOptions::new()
                    .first_pipe_instance(first)
                    .access_outbound(false)
                    .reject_remote_clients(true)
                    .create(&me)
                else {
                    tokio::time::sleep(Duration::from_secs(1)).await;
                    continue;
                };
                first = false;
                if s.connect().await.is_err() {
                    continue;
                }
                let mut b = Vec::new();
                let _ = tokio::time::timeout(Duration::from_secs(3), (&mut s).take(1 << 20).read_to_end(&mut b)).await;
                let v: Value = serde_json::from_slice(&b).unwrap_or(Value::Null);
                if v["quit"] == true {
                    let _ = p.send_event(Ask::Quit);
                }
                if v["show"] == true {
                    let _ = p.send_event(Ask::Show(""));
                }
                if let Some(l) = v["send"].as_array() {
                    let _ = p.send_event(Ask::Send(l.iter().filter_map(|x| x.as_str()).map(PathBuf::from).collect()));
                }
            }
        });
    }
    // What the engine reports goes to the page, at most a few times a second.
    {
        let (p, mut r) = (px.clone(), eng.listen());
        rt.spawn(async move {
            loop {
                let mut changed = false;
                let v = match r.recv().await {
                    Ok(v) => v,
                    Err(tokio::sync::broadcast::error::RecvError::Lagged(_)) => json!({"t": "changed"}),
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
        });
    }
    #[cfg(feature = "lab")]
    if let Some(port) =
        args.iter().position(|a| a == "--lab").and_then(|i| args.get(i + 1)).and_then(|p| p.parse().ok())
    {
        let (e, t, p) = (eng.clone(), tx.clone(), px.clone());
        rt.spawn(async move {
            let _ = linkwand_core::lab::serve(port, e, t, page, Arc::new(move |v| lab(&v, &p))).await;
        });
    }

    let _ = MenuEvent::receiver;
    let p = px.clone();
    let show = MenuItem::with_id("show", "Open LinkWand", true, None);
    let send = MenuItem::with_id("send", "Send files…", true, None);
    let hold = CheckMenuItem::with_id("pause", "Pause phone\tCtrl+Alt+.", true, false, None);
    let quit = MenuItem::with_id("quit", "Quit", true, None);
    let (out, inn) = (
        CheckMenuItem::with_id("clip_out", "Copies here go to the phone", true, true, None),
        CheckMenuItem::with_id("clip_in", "Copies on the phone come here", true, true, None),
    );
    let menu = Menu::new();
    menu.append_items(&[
        &show,
        &send,
        &PredefinedMenuItem::separator(),
        &out,
        &inn,
        &PredefinedMenuItem::separator(),
        &hold,
        &PredefinedMenuItem::separator(),
        &quit,
    ])?;
    {
        let (p, e, rt) = (p.clone(), eng.clone(), rt.handle().clone());
        MenuEvent::set_event_handler(Some(Arc::new(move |m: MenuEvent| match m.id.0.as_str() {
            "show" => {
                let _ = p.send_event(Ask::Show(""));
            }
            "quit" => {
                let _ = p.send_event(Ask::Quit);
            }
            "pause" => {
                let e = e.clone();
                rt.spawn(async move { e.pause(!e.paused()) });
            }
            k @ ("clip_out" | "clip_in") => {
                let (e, o) = (e.clone(), k == "clip_out");
                rt.spawn(async move {
                    let s = e.settings();
                    let _ = e.share(o, !(if o { s.clip_out } else { s.clip_in }));
                });
            }
            "send" => {
                let p = p.clone();
                std::thread::spawn(move || {
                    let f = pick(false);
                    if !f.is_empty() {
                        let _ = p.send_event(Ask::Send(f));
                    }
                });
            }
            _ => {}
        })));
    }
    {
        let p = p.clone();
        TrayIconEvent::set_event_handler(Some(move |e: TrayIconEvent| {
            if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = e {
                let _ = p.send_event(Ask::Show(""));
            }
        }));
    }

    let mut tray: Option<TrayIcon> = None;
    let mut face = ("", false);
    watch_taskbar(px.clone());
    let mut win: Option<(Window, WebView)> = None;
    let mut ctx = WebContext::new(Some(setup::data().join("page")));
    let mut told: Option<Instant> = None;
    let first = eng.state()["phones"].as_array().is_none_or(|p| p.is_empty());
    if !quiet || first && !quiet {
        let _ = px.send_event(Ask::Show(""));
    }
    ev.run(move |e, target, flow| {
        *flow = ControlFlow::Wait;
        let _ = &rt;
        match e {
            Event::NewEvents(tao::event::StartCause::Init) => {
                tray = TrayIconBuilder::new()
                    .with_menu(Box::new(menu.clone()))
                    .with_menu_on_left_click(false)
                    .with_tooltip("LinkWand")
                    .with_icon(picture("off", light_taskbar()))
                    .build()
                    .ok();
                let _ = px.send_event(Ask::Tray);
            }
            Event::WindowEvent { event: WindowEvent::CloseRequested, .. } => {
                // Closing the window keeps the link. The page itself is let go, and its memory with it.
                win = None;
                eng.notices_look(false);
                let e = eng.clone();
                rt.spawn(async move { e.pair_stop() });
                if !eng.settings().seen_guide {
                    let e = eng.clone();
                    rt.spawn(async move {
                        let _ = e.ui(json!({"do": "set", "key": "seen_guide", "value": true})).await;
                    });
                    toast(
                        &eng,
                        "LinkWand is still here",
                        "It waits beside the clock. Right click its icon to quit.",
                        None,
                    );
                }
            }
            Event::UserEvent(a) => match a {
                Ask::Show(go) => match open(target, &mut win, &mut ctx, &px) {
                    Ok(()) => {
                        if let (Some((_, v)), false) = (&win, go.is_empty()) {
                            let _ =
                                v.evaluate_script(&format!("window.__ev&&__ev({{\"t\":\"go\",\"page\":\"{go}\"}})"));
                        }
                    }
                    Err(e) => message(&format!(
                        "The window can't open, because Microsoft's WebView2 is missing or broken on this PC. It comes with Windows 11 and with Edge.\n\n{e}"
                    )),
                },
                #[cfg(feature = "lab")]
                Ask::Read(js, back) => {
                    if let Some((_, v)) = &win {
                        let _ = v.evaluate_script_with_callback(&js, move |said| {
                            let _ = back.send(said);
                        });
                    }
                }
                #[cfg(feature = "lab")]
                Ask::Menu => {
                    if let Some(t) = &tray {
                        t.show_menu()
                    }
                }
                Ask::Quit => {
                    win::pops::quit();
                    win = None;
                    tray = None;
                    win::aim::quit();
                    *flow = ControlFlow::Exit
                }
                Ask::Js(js) => {
                    if let Some((_, v)) = &win {
                        let _ = v.evaluate_script(&js);
                    }
                }
                Ask::Drag(d) => {
                    if let Some((_, v)) = &win {
                        let _ = v.evaluate_script(&format!("window.__ev&&__ev({d})"));
                    }
                }
                Ask::Tray => {
                    let s = eng.state();
                    let on = s["phones"]
                        .as_array()
                        .into_iter()
                        .flatten()
                        .find(|p| p["on"] == true)
                        .and_then(|p| p["name"].as_str())
                        .map(String::from);
                    let paused = s["paused"] == true;
                    hold.set_checked(paused);
                    let c = &s["settings"];
                    let (o, i) = (c["clip_out"] == true, c["clip_in"] == true);
                    out.set_checked(o);
                    inn.set_checked(i);
                    let way = match (o, i) {
                        (true, true) => "",
                        (true, false) => ". Clipboard: only to the phone",
                        (false, true) => ". Clipboard: only from the phone",
                        _ => ". Clipboard: off",
                    };
                    let f = if paused {
                        "pause"
                    } else if on.is_some() {
                        "on"
                    } else {
                        "off"
                    };
                    if let Some(t) = &tray {
                        let f = (f, light_taskbar());
                        if f != face {
                            let _ = t.set_icon(Some(picture(f.0, f.1)));
                            face = f
                        }
                        let _ = t.set_tooltip(Some(match (&on, paused) {
                            (_, true) => "LinkWand: phone is paused".to_string(),
                            (Some(n), _) => {
                                format!("LinkWand: {} is connected{way}", n.chars().take(40).collect::<String>())
                            }
                            _ => "LinkWand: no phone here".into(),
                        }));
                    }
                }
                Ask::Send(p) => {
                    if let Err(e) = {
                        let _g = rt.enter();
                        eng.send_files(p, None, None)
                    } {
                        toast(&eng, "Nothing was sent", &format!("{e:#}"), None)
                    } else if win.is_none() {
                        toast(&eng, "On its way to your phone", "", None)
                    }
                }
                Ask::Tell(k, w) => {
                    let seen = win.as_ref().is_some_and(|(w, _)| w.is_focused());
                    match k.as_str() {
                        "notices" => {
                            let _ = px.send_event(Ask::Show("notices"));
                        }
                        "asking" => {
                            let _ = px.send_event(Ask::Show("home"));
                        }
                        // Said even with the window open: the person has to know where to look.
                        "astray" => toast(&eng, "Saved in another folder", &w, None),
                        "landed" => {
                            if !seen && told.is_none_or(|t| t.elapsed() > Duration::from_millis(1500)) {
                                told = Some(Instant::now());
                                let p = PathBuf::from(&w);
                                toast(
                                    &eng,
                                    &p.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default(),
                                    "came from your phone. Click to open.",
                                    Some(&w),
                                )
                            }
                        }
                        "paused" => {
                            toast(&eng, "Phone is paused", "It can't touch this PC until you let it in again.", None)
                        }
                        "resumed" => toast(&eng, "Phone is back in", "", None),
                        _ => {}
                    }
                }
                Ask::Ui(s) => {
                    let v: Value = serde_json::from_str(&s).unwrap_or(Value::Null);
                    let id = v["id"].as_u64().unwrap_or(0);
                    let m = v["m"].clone();
                    let (e, p, d) = (eng.clone(), px.clone(), desk.clone());
                    let back = move |r: Result<Value>| {
                        let _ = p.send_event(Ask::Js(match r {
                            Ok(v) => format!("__re({id},true,{v})"),
                            Err(e) => format!("__re({id},false,{})", json!(format!("{e:#}"))),
                        }));
                    };
                    match m["do"].as_str().unwrap_or("") {
                        "app:pick" => {
                            std::thread::spawn(move || back(Ok(json!(pick(false)))));
                        }
                        "app:folder" => {
                            std::thread::spawn(move || back(Ok(json!(pick(true).first()))));
                        }
                        "app:carry" => {
                            let own = win.as_ref().map_or(0, |(w, _)| w.hwnd() as isize);
                            win::carry::start(
                                m["title"].as_str().unwrap_or("").chars().take(120).collect(),
                                own,
                                move |r| {
                                    use win::carry::End;
                                    back(Ok(match r {
                                        End::Into(d) => json!({"dir": d}),
                                        End::Nowhere => json!({"nowhere": true}),
                                        End::Back => json!({}),
                                    }))
                                },
                            );
                        }
                        _ => {
                            rt.spawn(async move {
                                let r = e.ui(m.clone()).await;
                                if m["do"] == "set" {
                                    let s = e.settings();
                                    *d.glow.lock().unwrap() = s.glow;
                                    if m["key"] == "start" && setup::is_installed_copy() {
                                        let _ = setup::autostart(s.start);
                                    }
                                }
                                back(r)
                            });
                        }
                    }
                }
            },
            _ => {}
        }
        let _ = started;
    })
}

fn open(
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
    let ico = image::load_from_memory(include_bytes!("../art/icon-256.png"))?.to_rgba8();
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

/// Whether the taskbar is light. That is a setting of its own, apart from the one for programs.
fn light_taskbar() -> bool {
    use windows::{core::w, Win32::System::Registry::*};
    let mut v = 0u32;
    let mut n = 4u32;
    unsafe {
        RegGetValueW(
            HKEY_CURRENT_USER,
            w!("Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize"),
            w!("SystemUsesLightTheme"),
            RRF_RT_REG_DWORD,
            None,
            Some(&mut v as *mut _ as _),
            Some(&mut n),
        )
        .is_ok()
            && v == 1
    }
}

/// Says so whenever the taskbar turns light or dark. It sleeps until then.
fn watch_taskbar(px: EventLoopProxy<Ask>) {
    use windows::{core::w, Win32::System::Registry::*};
    std::thread::spawn(move || unsafe {
        let mut k = HKEY::default();
        if RegOpenKeyExW(
            HKEY_CURRENT_USER,
            w!("Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize"),
            None,
            KEY_NOTIFY,
            &mut k,
        )
        .is_err()
        {
            return;
        }
        while RegNotifyChangeKeyValue(k, false, REG_NOTIFY_CHANGE_LAST_SET, None, false).is_ok() {
            if px.send_event(Ask::Tray).is_err() {
                break;
            }
        }
        let _ = RegCloseKey(k);
    });
}

/// The picture beside the clock. Each file holds it in seven sizes in a row, every one drawn for its size, so it is
/// never blurred.
fn picture(state: &str, light: bool) -> tray_icon::Icon {
    const SIZES: [u32; 7] = [16, 20, 24, 32, 40, 48, 64];
    let b: &[u8] = match (state, light) {
        ("on", false) => include_bytes!("../art/tray-on-dark.png"),
        ("on", true) => include_bytes!("../art/tray-on-light.png"),
        ("pause", false) => include_bytes!("../art/tray-pause-dark.png"),
        ("pause", true) => include_bytes!("../art/tray-pause-light.png"),
        (_, false) => include_bytes!("../art/tray-off-dark.png"),
        (_, true) => include_bytes!("../art/tray-off-light.png"),
    };
    let want = unsafe {
        windows::Win32::UI::WindowsAndMessaging::GetSystemMetrics(windows::Win32::UI::WindowsAndMessaging::SM_CXSMICON)
    }
    .max(16) as u32;
    let k = SIZES.iter().position(|s| *s >= want).unwrap_or(SIZES.len() - 1);
    let (x, s) = (SIZES[..k].iter().sum(), SIZES[k]);
    let i = image::load_from_memory(b).unwrap().to_rgba8();
    tray_icon::Icon::from_rgba(image::imageops::crop_imm(&i, x, 0, s, s).to_image().into_raw(), s, s).unwrap()
}

/// Windows' own window for choosing files or a folder.
fn pick(folder: bool) -> Vec<PathBuf> {
    use windows::Win32::{System::Com::*, UI::Shell::*};
    unsafe {
        let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
        let r = (|| -> windows::core::Result<Vec<PathBuf>> {
            let d: IFileOpenDialog = CoCreateInstance(&FileOpenDialog, None, CLSCTX_ALL)?;
            d.SetOptions(
                d.GetOptions()? | FOS_FORCEFILESYSTEM | if folder { FOS_PICKFOLDERS } else { FOS_ALLOWMULTISELECT },
            )?;
            d.Show(Some(windows::Win32::UI::WindowsAndMessaging::GetForegroundWindow()))?;
            let l = d.GetResults()?;
            let mut o = vec![];
            for i in 0..l.GetCount()? {
                let p = l.GetItemAt(i)?.GetDisplayName(SIGDN_FILESYSPATH)?;
                o.push(PathBuf::from(p.to_string().unwrap_or_default()));
                CoTaskMemFree(Some(p.0 as _))
            }
            Ok(o)
        })();
        CoUninitialize();
        r.unwrap_or_default()
    }
}

/// A Windows notification. Clicking it opens the file, if there is one.
fn toast(e: &Engine, title: &str, text: &str, open: Option<&str>) {
    if !e.settings().notes {
        return;
    }
    use windows::{
        core::{w, HSTRING},
        Data::Xml::Dom::XmlDocument,
        Win32::System::Registry::*,
        UI::Notifications::*,
    };
    const ID: &str = "com.urujlabs.linkwand";
    let esc = |s: &str| {
        s.replace('&', "&amp;")
            .replace('<', "&lt;")
            .replace('>', "&gt;")
            .replace('"', "&quot;")
            .chars()
            .filter(|c| !c.is_control())
            .collect::<String>()
    };
    let _ = (|| -> windows::core::Result<()> {
        unsafe {
            let mut k = HKEY::default();
            RegCreateKeyExW(
                HKEY_CURRENT_USER,
                w!("Software\\Classes\\AppUserModelId\\com.urujlabs.linkwand"),
                None,
                None,
                REG_OPTION_NON_VOLATILE,
                KEY_WRITE,
                None,
                &mut k,
                None,
            )
            .ok()?;
            let n: Vec<u8> = win::front::wide("LinkWand").iter().flat_map(|u| u.to_le_bytes()).collect();
            let _ = RegSetValueExW(k, w!("DisplayName"), None, REG_SZ, Some(&n));
            let _ = RegCloseKey(k);
        }
        let uri = open
            .map(|p| {
                format!(
                    " activationType=\"protocol\" launch=\"file:///{}\"",
                    esc(&p
                        .replace('\\', "/")
                        .bytes()
                        .map(|b| if b.is_ascii_alphanumeric() || b"/:-_.~".contains(&b) {
                            (b as char).to_string()
                        } else {
                            format!("%{b:02X}")
                        })
                        .collect::<String>())
                )
            })
            .unwrap_or_default();
        let x = XmlDocument::new()?;
        x.LoadXml(&HSTRING::from(format!(
            "<toast{uri}><visual><binding template=\"ToastGeneric\"><text>{}</text>{}</binding></visual><audio silent=\"true\"/></toast>",
            esc(title),
            if text.is_empty() { String::new() } else { format!("<text>{}</text>", esc(text)) }
        )))?;
        ToastNotificationManager::CreateToastNotifierWithId(&HSTRING::from(ID))?
            .Show(&ToastNotification::CreateToastNotification(&x)?)
    })();
    let _ = shell::known;
}

/// What tests may ask of the real thing.
#[cfg(feature = "lab")]
fn lab(v: &Value, p: &EventLoopProxy<Ask>) -> Value {
    use windows::Win32::{Foundation::POINT, UI::WindowsAndMessaging::*};
    match v["t"].as_str().unwrap_or("") {
        "cursor" => {
            let mut c = POINT::default();
            unsafe {
                let _ = GetCursorPos(&mut c);
            }
            json!([c.x, c.y])
        }
        "monitors" => json!(win::shot::monitors().iter().map(|m| json!([m.x, m.y, m.w, m.h])).collect::<Vec<_>>()),
        "windows" => win::shot::list(),
        "place" => {
            unsafe {
                let _ = SetCursorPos(v["x"].as_i64().unwrap_or(0) as i32, v["y"].as_i64().unwrap_or(0) as i32);
            }
            Value::Null
        }
        "show" => {
            let _ = p.send_event(Ask::Show(""));
            Value::Null
        }
        "js" => {
            let _ = p.send_event(Ask::Js(v["js"].as_str().unwrap_or("").into()));
            Value::Null
        }
        "quit" => {
            let _ = p.send_event(Ask::Quit);
            Value::Null
        }
        "carry" => json!(win::carry::says()),
        "carry_sample" => {
            win::carry::sample(std::path::Path::new(v["to"].as_str().unwrap_or(".")));
            Value::Null
        }
        // What the page in the window makes of this, such as where something is.
        "read" => {
            let (back, said) = std::sync::mpsc::channel();
            let _ = p.send_event(Ask::Read(v["js"].as_str().unwrap_or("").into(), back));
            said.recv_timeout(std::time::Duration::from_secs(3))
                .ok()
                .and_then(|s| serde_json::from_str(&s).ok())
                .unwrap_or(Value::Null)
        }
        "menu" => {
            let _ = p.send_event(Ask::Menu);
            Value::Null
        }
        // Straight to Windows, without the app's own care, to see what Windows itself lets through: moves, buttons, the
        // wheel and keys, or placing the pointer.
        "raw" => {
            use linkwand_core::input::Input;
            let n = |i: usize| v["is"][i].as_i64().unwrap_or(0);
            let l = [match v["is"][0].as_str().unwrap_or("") {
                "move" => Input::Move(n(1) as i16 * 8, n(2) as i16 * 8),
                "button" => Input::Button(n(1) as u8, n(2) == 1),
                "wheel" => Input::Wheel(n(1) as i16, 0),
                "key" => Input::Key(n(1) as u16, n(2) == 1),
                _ => return Value::Null,
            }];
            if v["care"] == true {
                win::guard::send(&l)
            } else {
                win::keys::send(&l)
            }
            Value::Null
        }
        "regain" => win::guard::regain(v["how"].as_str().unwrap_or(""), v["title"].as_str().unwrap_or("")),
        "attempt" => win::guard::attempt(
            v["how"].as_str().unwrap_or(""),
            v["dx"].as_i64().unwrap_or(0) as i32,
            v["dy"].as_i64().unwrap_or(0) as i32,
        ),
        "sees" => {
            let h = unsafe { GetForegroundWindow() };
            let mut c = POINT::default();
            let u = unsafe {
                let _ = GetCursorPos(&mut c);
                GetAncestor(WindowFromPoint(c), GA_ROOT)
            };
            json!({
                "front": win::front::app(h).1,
                "front_above": win::front::above(h),
                "under": win::front::app(u).1,
                "under_above": win::front::above(u),
                "title": win::shot::title(h),
                "at": [c.x, c.y],
                "over": win::guard::sight().0,
                "refused": win::guard::REFUSED.load(std::sync::atomic::Ordering::Relaxed),
                "marked": win::guard::marked(),
                "left_down": unsafe { windows::Win32::UI::Input::KeyboardAndMouse::GetAsyncKeyState(1) } < 0
            })
        }
        "pops" => win::pops::listed(),
        "hand" => win::pops::hand(v["do"].as_str().unwrap_or(""), v["what"].as_str().unwrap_or("")),
        "closed" => json!(std::mem::take(&mut *win::pops::CLOSED.lock().unwrap())),
        "click" => win::pops::click(v["args"].as_str().unwrap_or(""), v["typed"].as_str().map(String::from)),
        "locked" => json!(win::pops::locked()),
        "clipboard" => json!(win::clip::describe()),
        "glow" => {
            win::glow::play(win::glow::Kind::Landed);
            Value::Null
        }
        "overhear" => {
            match win::sound::overhear(v["id"].as_str().unwrap_or(""), v["seconds"].as_f64().unwrap_or(2.0) as f32) {
                Ok(all) => {
                    let mut told = linkwand_cam::mic::measure(&all);
                    // The recording is a plain sound file: 48000 samples a second, one channel, after 44 bytes about
                    // it.
                    if let Some(file) = v["like"].as_str().and_then(|p| std::fs::read(p).ok()) {
                        let recording: Vec<f32> = file[44..]
                            .chunks_exact(2)
                            .map(|b| i16::from_le_bytes([b[0], b[1]]) as f32 / 32768.0)
                            .collect();
                        let l = linkwand_cam::mic::alike(&all, &recording);
                        told["alike"] = json!({
                            "least": l.least,
                            "half": l.half,
                            "worst": l.worst,
                            "bad": l.bad,
                            "pieces": l.pieces
                        })
                    }
                    told
                }
                Err(e) => json!({ "error": format!("{e:#}") }),
            }
        }
        "screen" => {
            let m = win::shot::monitors();
            match win::shot::screen(m[0]).and_then(|i| Ok(i.save(v["path"].as_str().unwrap_or("screen.png"))?)) {
                Ok(()) => json!(true),
                Err(e) => json!(e.to_string()),
            }
        }
        "tabs" => win::aim::tell(v),
        "find" => win::aim::find(v),
        "put" => win::aim::put(v),
        "shut" => win::shot::close_to_pictures(v),
        "chain" => win::aim::chain(v),
        "markers" => match win::aim::aim(v["on"] == true) {
            Ok(v) => v,
            Err(e) => json!(e.to_string()),
        },
        _ => Value::Null,
    }
}
