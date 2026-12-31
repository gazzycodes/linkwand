//! The icon beside the clock, and the menu under it.
use super::{dialogs, Ask};
use anyhow::Result;
use linkwand_core::engine::Engine;
use serde_json::Value;
use std::sync::Arc;
use tao::event_loop::EventLoopProxy;
use tokio::runtime::Handle;
use tray_icon::{
    menu::{CheckMenuItem, Menu, MenuEvent, MenuItem, PredefinedMenuItem},
    MouseButton, MouseButtonState, TrayIcon, TrayIconBuilder, TrayIconEvent,
};

pub struct Tray {
    menu: Menu,
    out: CheckMenuItem,
    inn: CheckMenuItem,
    hold: CheckMenuItem,
    icon: Option<TrayIcon>,
    /// Which picture it shows, and whether that is the one for a light taskbar.
    face: (&'static str, bool),
}

impl Tray {
    /// Only gets the menu ready. The icon has to wait until the event loop runs.
    pub fn new(p: &EventLoopProxy<Ask>, e: &Arc<Engine>, rt: &Handle) -> Result<Tray> {
        let show = MenuItem::with_id("show", "Open LinkWand", true, None);
        let send = MenuItem::with_id("send", "Send files…", true, None);
        let out = CheckMenuItem::with_id("clip_out", "Copies here go to the phone", true, true, None);
        let inn = CheckMenuItem::with_id("clip_in", "Copies on the phone come here", true, true, None);
        let hold = CheckMenuItem::with_id("pause", "Pause phone\tCtrl+Alt+.", true, false, None);
        let quit = MenuItem::with_id("quit", "Quit", true, None);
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
        answer_menu(p.clone(), e.clone(), rt.clone());
        let p = p.clone();
        TrayIconEvent::set_event_handler(Some(move |e: TrayIconEvent| {
            if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = e {
                let _ = p.send_event(Ask::Show(""));
            }
        }));
        Ok(Tray { menu, out, inn, hold, icon: None, face: ("", false) })
    }

    pub fn appear(&mut self) {
        self.icon = TrayIconBuilder::new()
            .with_menu(Box::new(self.menu.clone()))
            .with_menu_on_left_click(false)
            .with_tooltip("LinkWand")
            .with_icon(picture("off", light_taskbar()))
            .build()
            .ok();
    }

    pub fn vanish(&mut self) {
        self.icon = None
    }

    #[cfg(feature = "lab")]
    pub fn open_menu(&self) {
        if let Some(t) = &self.icon {
            t.show_menu()
        }
    }

    /// Brings picture, words and check marks in line with how things are now.
    pub fn refresh(&mut self, state: &Value) {
        let on =
            state["phones"].as_array().into_iter().flatten().find(|p| p["on"] == true).and_then(|p| p["name"].as_str());
        let paused = state["paused"] == true;
        let (out, inn) = (state["settings"]["clip_out"] == true, state["settings"]["clip_in"] == true);
        self.hold.set_checked(paused);
        self.out.set_checked(out);
        self.inn.set_checked(inn);
        let Some(icon) = &self.icon else { return };
        let face = match (paused, on) {
            (true, _) => "pause",
            (_, Some(_)) => "on",
            _ => "off",
        };
        let face = (face, light_taskbar());
        if face != self.face {
            let _ = icon.set_icon(Some(picture(face.0, face.1)));
            self.face = face
        }
        let way = match (out, inn) {
            (true, true) => "",
            (true, false) => ". Clipboard: only to the phone",
            (false, true) => ". Clipboard: only from the phone",
            _ => ". Clipboard: off",
        };
        let _ = icon.set_tooltip(Some(match (on, paused) {
            (_, true) => "LinkWand: phone is paused".to_string(),
            (Some(n), _) => format!("LinkWand: {} is connected{way}", n.chars().take(40).collect::<String>()),
            _ => "LinkWand: no phone here".into(),
        }));
    }
}

fn answer_menu(p: EventLoopProxy<Ask>, e: Arc<Engine>, rt: Handle) {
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
            let (e, out) = (e.clone(), k == "clip_out");
            rt.spawn(async move {
                let s = e.settings();
                let _ = e.share(out, !(if out { s.clip_out } else { s.clip_in }));
            });
        }
        "send" => {
            let p = p.clone();
            std::thread::spawn(move || {
                let files = dialogs::pick(false);
                if !files.is_empty() {
                    let _ = p.send_event(Ask::Send(files));
                }
            });
        }
        _ => {}
    })));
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
pub fn watch_taskbar(px: EventLoopProxy<Ask>) {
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
        ("on", false) => include_bytes!("../../art/tray-on-dark.png"),
        ("on", true) => include_bytes!("../../art/tray-on-light.png"),
        ("pause", false) => include_bytes!("../../art/tray-pause-dark.png"),
        ("pause", true) => include_bytes!("../../art/tray-pause-light.png"),
        (_, false) => include_bytes!("../../art/tray-off-dark.png"),
        (_, true) => include_bytes!("../../art/tray-off-light.png"),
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
