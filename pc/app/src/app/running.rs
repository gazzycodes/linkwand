//! What happens in the event loop, from start to quit: the window, the icon and everything that is asked of them.
use super::{dialogs, tray::Tray, window, Ask};
use crate::win::{self, carry, setup};
use anyhow::Result;
use linkwand_core::engine::Engine;
use serde_json::{json, Value};
use std::path::PathBuf;
use std::sync::Arc;
use std::time::{Duration, Instant};
use tao::{
    event::{Event, StartCause, WindowEvent},
    event_loop::{ControlFlow, EventLoopProxy, EventLoopWindowTarget},
    platform::windows::WindowExtWindows,
    window::Window,
};
use tokio::runtime::Runtime;
use wry::{WebContext, WebView};

pub struct Running {
    eng: Arc<Engine>,
    desk: Arc<win::Windows>,
    rt: Runtime,
    px: EventLoopProxy<Ask>,
    tray: Tray,
    /// Only there while the window is open.
    win: Option<(Window, WebView)>,
    ctx: WebContext,
    /// When it last said that something arrived, so that ten files don't say it ten times.
    told: Option<Instant>,
}

impl Running {
    pub fn new(eng: Arc<Engine>, desk: Arc<win::Windows>, rt: Runtime, px: EventLoopProxy<Ask>, tray: Tray) -> Running {
        let ctx = WebContext::new(Some(setup::data().join("page")));
        Running { eng, desk, rt, px, tray, win: None, ctx, told: None }
    }

    pub fn on(&mut self, e: Event<Ask>, target: &EventLoopWindowTarget<Ask>, flow: &mut ControlFlow) {
        *flow = ControlFlow::Wait;
        match e {
            Event::NewEvents(StartCause::Init) => {
                self.tray.appear();
                let _ = self.px.send_event(Ask::Tray);
            }
            Event::WindowEvent { event: WindowEvent::CloseRequested, .. } => self.closed(),
            Event::UserEvent(Ask::Quit) => {
                win::pops::quit();
                self.win = None;
                self.tray.vanish();
                win::aim::quit();
                *flow = ControlFlow::Exit
            }
            Event::UserEvent(a) => self.asked(a, target),
            _ => {}
        }
    }

    /// Closing the window keeps the link. The page itself is let go, and its memory with it.
    fn closed(&mut self) {
        self.win = None;
        self.eng.notices_look(false);
        let e = self.eng.clone();
        self.rt.spawn(async move { e.pair_stop() });
        if !self.eng.settings().seen_guide {
            let e = self.eng.clone();
            self.rt.spawn(async move {
                let _ = e.ui(json!({"do": "set", "key": "seen_guide", "value": true})).await;
            });
            self.toast("LinkWand is still here", "It waits beside the clock. Right click its icon to quit.");
        }
    }

    fn asked(&mut self, a: Ask, target: &EventLoopWindowTarget<Ask>) {
        match a {
            Ask::Show(page) => match window::open(target, &mut self.win, &mut self.ctx, &self.px) {
                Ok(()) if page.is_empty() => {}
                Ok(()) => self.js(&format!("window.__ev&&__ev({{\"t\":\"go\",\"page\":\"{page}\"}})")),
                Err(e) => dialogs::message(&format!(
                    "The window can't open, because Microsoft's WebView2 is missing or broken on this PC. It comes \
                     with Windows 11 and with Edge.\n\n{e}"
                )),
            },
            Ask::Js(js) => self.js(&js),
            Ask::Drag(d) => self.js(&format!("window.__ev&&__ev({d})")),
            Ask::Tray => self.tray.refresh(&self.eng.state()),
            Ask::Send(files) => {
                let sent = {
                    let _inside = self.rt.enter();
                    self.eng.send_files(files, None, None)
                };
                match sent {
                    Err(e) => self.toast("Nothing was sent", &format!("{e:#}")),
                    Ok(_) if self.win.is_none() => self.toast("On its way to your phone", ""),
                    Ok(_) => {}
                }
            }
            Ask::Tell(what, words) => self.tell(&what, &words),
            Ask::Ui(s) => self.answer(&s),
            Ask::Quit => {}
            #[cfg(feature = "lab")]
            Ask::Menu => self.tray.open_menu(),
            #[cfg(feature = "lab")]
            Ask::Read(js, back) => {
                if let Some((_, page)) = &self.win {
                    let _ = page.evaluate_script_with_callback(&js, move |said| {
                        let _ = back.send(said);
                    });
                }
            }
        }
    }

    fn js(&self, js: &str) {
        if let Some((_, page)) = &self.win {
            let _ = page.evaluate_script(js);
        }
    }

    fn toast(&self, title: &str, text: &str) {
        dialogs::toast(&self.eng, title, text, None)
    }

    fn tell(&mut self, what: &str, words: &str) {
        match what {
            "notices" => {
                let _ = self.px.send_event(Ask::Show("notices"));
            }
            "asking" => {
                let _ = self.px.send_event(Ask::Show("home"));
            }
            // Said even with the window open: the person has to know where to look.
            "astray" => self.toast("Saved in another folder", words),
            "landed" => {
                let in_front = self.win.as_ref().is_some_and(|(w, _)| w.is_focused());
                if !in_front && self.told.is_none_or(|t| t.elapsed() > Duration::from_millis(1500)) {
                    self.told = Some(Instant::now());
                    let name =
                        PathBuf::from(words).file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
                    dialogs::toast(&self.eng, &name, "came from your phone. Click to open.", Some(words))
                }
            }
            "paused" => self.toast("Phone is paused", "It can't touch this PC until you let it in again."),
            "resumed" => self.toast("Phone is back in", ""),
            _ => {}
        }
    }

    /// A question from the page. What needs a window of Windows is done here, the rest by the engine.
    fn answer(&self, asked: &str) {
        let v: Value = serde_json::from_str(asked).unwrap_or(Value::Null);
        let id = v["id"].as_u64().unwrap_or(0);
        let m = v["m"].clone();
        let px = self.px.clone();
        let back = move |r: Result<Value>| {
            let _ = px.send_event(Ask::Js(match r {
                Ok(v) => format!("__re({id},true,{v})"),
                Err(e) => format!("__re({id},false,{})", json!(format!("{e:#}"))),
            }));
        };
        match m["do"].as_str().unwrap_or("") {
            "app:pick" => {
                std::thread::spawn(move || back(Ok(json!(dialogs::pick(false)))));
            }
            "app:folder" => {
                std::thread::spawn(move || back(Ok(json!(dialogs::pick(true).first()))));
            }
            "app:carry" => {
                let own = self.win.as_ref().map_or(0, |(w, _)| w.hwnd() as isize);
                let title = m["title"].as_str().unwrap_or("").chars().take(120).collect();
                carry::start(title, own, move |r| {
                    back(Ok(match r {
                        carry::End::Into(d) => json!({"dir": d}),
                        carry::End::Nowhere => json!({"nowhere": true}),
                        carry::End::Back => json!({}),
                    }))
                });
            }
            _ => {
                let (e, desk) = (self.eng.clone(), self.desk.clone());
                self.rt.spawn(async move {
                    let r = e.ui(m.clone()).await;
                    if m["do"] == "set" {
                        let s = e.settings();
                        *desk.glow.lock().unwrap() = s.glow;
                        if m["key"] == "start" && setup::is_installed_copy() {
                            let _ = setup::autostart(s.start);
                        }
                    }
                    back(r)
                });
            }
        }
    }
}
