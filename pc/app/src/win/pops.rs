//! The phone's notifications as Windows' own: they follow its Do not disturb, and one can be answered right there. What
//! they say is handed to Windows only while it's shown, and everything is taken back when it's cleared, when LinkWand
//! quits and when it starts anew.
use super::{front::wide, setup};
use anyhow::Result;
use linkwand_core::{desk::Event, notices::Pop};
use serde_json::json;
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use tokio::sync::mpsc::UnboundedSender;
use windows::core::{implement, IUnknown, Interface, Ref, BOOL, GUID, HSTRING, PCWSTR};
use windows::Data::Xml::Dom::XmlDocument;
use windows::Foundation::{DateTime, IReference, PropertyValue, TypedEventHandler};
use windows::Win32::{
    Foundation::*,
    System::{Com::*, Registry::*, RemoteDesktop::*},
    UI::Notifications::*,
};
use windows::UI::Notifications::*;

pub const ID: &str = "com.urujlabs.linkwand";
const GROUP: &str = "phone";
/// Windows calls back through this class when something in a notification is pressed.
const CLASS: GUID = GUID::from_u128(0xE9FFC6496DFD4CF8BF732C334F45C965);
const CLASS_NAME: &str = "{E9FFC649-6DFD-4CF8-BF73-2C334F45C965}";
/// A click is Windows' message about something shown earlier. This makes sure it was shown by this very run.
static RUN: OnceLock<String> = OnceLock::new();
static TX: OnceLock<UnboundedSender<Event>> = OnceLock::new();

struct Shown {
    _toast: ToastNotification,
    files: Vec<PathBuf>,
    quick: Vec<String>,
    pressed: Option<Instant>,
}
static SHOWN: OnceLock<Mutex<HashMap<u64, Shown>>> = OnceLock::new();

fn shown() -> &'static Mutex<HashMap<u64, Shown>> {
    SHOWN.get_or_init(Default::default)
}

fn folder() -> PathBuf {
    setup::data().join("pops")
}

fn tag(n: u64) -> String {
    format!("{}-{n}", RUN.get().map_or("", |r| r))
}

/// Writes a line of text into the registry, for this Windows user alone.
pub fn write(key: &str, name: Option<&str>, v: &str) -> Result<()> {
    unsafe {
        let mut k = HKEY::default();
        RegCreateKeyExW(
            HKEY_CURRENT_USER,
            &HSTRING::from(key),
            None,
            None,
            REG_OPTION_NON_VOLATILE,
            KEY_WRITE,
            None,
            &mut k,
            None,
        )
        .ok()?;
        let b: Vec<u8> = wide(v).iter().flat_map(|u| u.to_le_bytes()).collect();
        let n = name.map(HSTRING::from);
        let r = RegSetValueExW(k, n.as_ref().map_or(PCWSTR::null(), |n| PCWSTR(n.as_ptr())), None, REG_SZ, Some(&b));
        let _ = RegCloseKey(k);
        r.ok()?;
        Ok(())
    }
}

/// Tells Windows who shows these, and waits for its calls. What an earlier run left behind goes first.
pub fn watch(tx: UnboundedSender<Event>) {
    let _ = TX.set(tx);
    let _ = RUN.set(linkwand_core::id::random::<4>().iter().map(|b| format!("{b:02x}")).collect());
    let _ = (|| -> Result<()> {
        let icon = setup::data().join("icon.png");
        std::fs::create_dir_all(setup::data())?;
        std::fs::write(&icon, include_bytes!("../../art/icon-256.png"))?;
        let app = format!("Software\\Classes\\AppUserModelId\\{ID}");
        write(&app, Some("DisplayName"), "LinkWand")?;
        write(&app, Some("IconUri"), &icon.display().to_string())?;
        write(&app, Some("CustomActivator"), CLASS_NAME)?;
        write(
            &format!("Software\\Classes\\CLSID\\{CLASS_NAME}\\LocalServer32"),
            None,
            &format!("\"{}\" --quiet", std::env::current_exe()?.display()),
        )
    })();
    unpop(None);
    let _ = std::fs::remove_dir_all(folder());
    std::thread::spawn(|| unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        let f: IClassFactory = Factory.into();
        if CoRegisterClassObject(&CLASS, &f, CLSCTX_LOCAL_SERVER, REGCLS_MULTIPLEUSE).is_ok() {
            loop {
                std::thread::park()
            }
        }
    });
}

#[implement(IClassFactory)]
struct Factory;

impl IClassFactory_Impl for Factory_Impl {
    fn CreateInstance(
        &self,
        outer: Ref<'_, IUnknown>,
        id: *const GUID,
        to: *mut *mut core::ffi::c_void,
    ) -> windows::core::Result<()> {
        if outer.is_some() {
            return Err(CLASS_E_NOAGGREGATION.into());
        }
        let c: INotificationActivationCallback = Click.into();
        unsafe { c.query(id, to).ok() }
    }

    fn LockServer(&self, _: BOOL) -> windows::core::Result<()> {
        Ok(())
    }
}

#[implement(INotificationActivationCallback)]
struct Click;

impl INotificationActivationCallback_Impl for Click_Impl {
    fn Activate(
        &self,
        _: &PCWSTR,
        args: &PCWSTR,
        data: *const NOTIFICATION_USER_INPUT_DATA,
        count: u32,
    ) -> windows::core::Result<()> {
        let typed = if data.is_null() {
            None
        } else {
            unsafe { std::slice::from_raw_parts(data, count as usize) }
                .iter()
                .find(|d| unsafe { d.Key.to_string() }.is_ok_and(|k| k == "r"))
                .and_then(|d| unsafe { d.Value.to_string() }.ok())
        };
        pressed(&unsafe { args.to_string() }.unwrap_or_default(), typed);
        Ok(())
    }
}

/// `what run-number more`, the way `xml` writes it.
fn pressed(args: &str, typed: Option<String>) {
    let mut p = args.splitn(3, ' ');
    let (what, whose, more) = (p.next().unwrap_or(""), p.next().unwrap_or(""), p.next().unwrap_or(""));
    let Some((run, n)) = whose.split_once('-') else { return };
    if RUN.get().is_none_or(|r| r != run) {
        return;
    }
    let Ok(n) = n.parse::<u64>() else { return };
    let quick = {
        let mut s = shown().lock().unwrap();
        let x = s.get_mut(&n);
        let q = x.as_ref().and_then(|x| x.quick.get(more.parse::<usize>().ok()?).cloned());
        if let Some(x) = x {
            if x.pressed.is_some_and(|t| t.elapsed() < Duration::from_millis(700)) {
                return;
            }
            x.pressed = Some(Instant::now())
        }
        q
    };
    let v = match what {
        "reply" => json!({"n": n, "do": "reply", "text": typed.unwrap_or_default()}),
        "quick" => json!({"n": n, "do": "reply", "text": quick.unwrap_or_default()}),
        "act" => json!({"n": n, "do": "act", "k": more}),
        "copy" => json!({"n": n, "do": "copy"}),
        "open" => json!({"n": n, "do": "open"}),
        _ => return,
    };
    if let Some(t) = TX.get() {
        let _ = t.send(Event::Notice(v));
    }
}

pub fn esc(s: &str) -> String {
    let mut o = String::new();
    for c in s.chars() {
        match c {
            '&' => o += "&amp;",
            '<' => o += "&lt;",
            '>' => o += "&gt;",
            '"' => o += "&quot;",
            '\n' => o += "&#10;",
            c if c.is_control() || matches!(c, '\u{fffe}' | '\u{ffff}') => {}
            c => o.push(c),
        }
    }
    o
}

fn few(s: &str, most: usize) -> String {
    if s.chars().count() <= most {
        s.into()
    } else {
        s.chars().take(most - 1).chain(['…']).collect()
    }
}

fn place(p: &std::path::Path) -> String {
    format!(
        "file:///{}",
        p.display().to_string().replace('\\', "/").replace('%', "%25").replace(' ', "%20").replace('#', "%23")
    )
}

fn xml(p: &Pop, tag: &str, face: Option<&PathBuf>, pic: Option<&PathBuf>) -> String {
    let mut a = vec![];
    let mut input = String::new();
    let button = |n: &str, args: String, more: &str| {
        format!(
            "<action content=\"{}\" arguments=\"{}\" activationType=\"foreground\"{more}/>",
            esc(&few(n, 40)),
            esc(&args)
        )
    };
    if let Some(r) = &p.reply {
        input = format!("<input id=\"r\" type=\"text\" placeHolderContent=\"{}\"/>", esc(&few(r, 40)));
        a.push(button("Send", format!("reply {tag}"), " hint-inputId=\"r\""))
    }
    if let Some(c) = &p.code {
        a.push(button(&format!("Copy {c}"), format!("copy {tag}"), ""))
    }
    for (i, q) in p.quick.iter().enumerate() {
        a.push(button(q, format!("quick {tag} {i}"), ""))
    }
    for (k, n) in &p.acts {
        a.push(button(n, format!("act {tag} {k}"), ""))
    }
    a.truncate(5);
    let image = |f: Option<&PathBuf>, how: &str| {
        f.map(|f| format!("<image src=\"{}\"{how}/>", esc(&place(f)))).unwrap_or_default()
    };
    format!(
        "<toast launch=\"open {tag}\" activationType=\"foreground\"><visual><binding template=\"ToastGeneric\"><text hint-maxLines=\"1\">{}</text>{}{}{}{}</binding></visual><actions>{input}{}</actions>{}</toast>",
        esc(&few(&p.title, 120)),
        if p.text.is_empty() { String::new() } else { format!("<text>{}</text>", esc(&few(&p.text, 400))) },
        image(
            face,
            if p.round {
                " placement=\"appLogoOverride\" hint-crop=\"circle\""
            } else {
                " placement=\"appLogoOverride\""
            }
        ),
        image(pic, ""),
        if p.app.is_empty() || p.app == p.title {
            String::new()
        } else {
            format!("<text placement=\"attribution\">{}</text>", esc(&p.app))
        },
        a.concat(),
        if p.sound { "<audio src=\"ms-winsoundevent:Notification.IM\"/>" } else { "<audio silent=\"true\"/>" }
    )
}

pub fn pop(p: &Pop) -> Result<()> {
    static NEXT: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
    let k = NEXT.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    let mut files = vec![];
    let mut keep = |b: &[u8], end: &str| -> Option<PathBuf> {
        if b.is_empty() {
            return None;
        }
        let f = folder();
        std::fs::create_dir_all(&f).ok()?;
        let f = f.join(format!("{}-{k}{end}", tag(p.n)));
        std::fs::write(&f, b).ok()?;
        files.push(f.clone());
        Some(f)
    };
    let (face, pic) = (keep(&p.face, ".png"), keep(&p.pic, ".jpg"));
    let t = tag(p.n);
    let x = XmlDocument::new()?;
    x.LoadXml(&HSTRING::from(xml(p, &t, face.as_ref(), pic.as_ref())))?;
    let n = ToastNotification::CreateToastNotification(&x)?;
    n.SetTag(&HSTRING::from(&t))?;
    n.SetGroup(&HSTRING::from(GROUP))?;
    let _ = n.SetExpiresOnReboot(true);
    let end = SystemTime::now().duration_since(UNIX_EPOCH)?.as_secs() as i64 + 12 * 3600;
    if let Ok(d) = PropertyValue::CreateDateTime(DateTime { UniversalTime: (end + 11_644_473_600) * 10_000_000 })
        .and_then(|d| d.cast::<IReference<DateTime>>())
    {
        let _ = n.SetExpirationTime(&d);
    }
    // Closed by hand and gone from Windows' list too: done with. What only moved into that list isn't. A press closes
    // it as well, and that is no clearing.
    let me = p.n;
    n.Dismissed(&TypedEventHandler::<ToastNotification, ToastDismissedEventArgs>::new(move |_, a| {
        let by_hand = a.as_ref().is_some_and(|a| a.Reason().is_ok_and(|r| r == ToastDismissalReason::UserCanceled));
        let why = a.as_ref().and_then(|a| a.Reason().ok()).map_or(-1, |r| r.0);
        std::thread::spawn(move || {
            std::thread::sleep(Duration::from_millis(900));
            let there = still(me);
            #[cfg(feature = "lab")]
            CLOSED.lock().unwrap().push(json!({"n": me, "why": why, "there": there}));
            let _ = why;
            if by_hand
                && me != 0
                && there == Some(false)
                && shown().lock().unwrap().get(&me).is_some_and(|s| s.pressed.is_none())
            {
                if let Some(t) = TX.get() {
                    let _ = t.send(Event::Notice(json!({"n": me, "do": "clear"})));
                }
            }
        });
        Ok(())
    }))?;
    let old =
        shown().lock().unwrap().insert(p.n, Shown { _toast: n.clone(), files, quick: p.quick.clone(), pressed: None });
    ToastNotificationManager::CreateToastNotifierWithId(&HSTRING::from(ID))?.Show(&n)?;
    if let Some(o) = old {
        for f in o.files {
            let _ = std::fs::remove_file(f);
        }
    }
    Ok(())
}

/// Whether it still waits in Windows' list. Nothing when Windows doesn't say.
fn still(n: u64) -> Option<bool> {
    let t = tag(n);
    let l = ToastNotificationManager::History().ok()?.GetHistoryWithId(&HSTRING::from(ID)).ok()?;
    Some(l.into_iter().any(|x| x.Tag().is_ok_and(|x| x == t)))
}

/// For tests: what closed, and what Windows didn't take.
#[cfg(feature = "lab")]
pub static CLOSED: Mutex<Vec<serde_json::Value>> = Mutex::new(vec![]);

pub fn unpop(n: Option<u64>) {
    let gone: Vec<Shown> = {
        let mut s = shown().lock().unwrap();
        match n {
            Some(n) => {
                let Some(x) = s.remove(&n) else { return };
                vec![x]
            }
            None => s.drain().map(|x| x.1).collect(),
        }
    };
    let _ = (|| -> windows::core::Result<()> {
        let h = ToastNotificationManager::History()?;
        match n {
            Some(n) => h.RemoveGroupedTagWithId(&HSTRING::from(tag(n)), &HSTRING::from(GROUP), &HSTRING::from(ID)),
            None => h.RemoveGroupWithId(&HSTRING::from(GROUP), &HSTRING::from(ID)),
        }
    })();
    for f in gone.into_iter().flat_map(|g| g.files) {
        let _ = std::fs::remove_file(f);
    }
}

/// Leaves nothing behind in Windows' list or on the disk.
pub fn quit() {
    unpop(None);
    let _ = std::fs::remove_dir_all(folder());
}

pub fn uninstall() {
    quit();
    let _ = std::fs::remove_file(setup::data().join("icon.png"));
    for k in [format!("Software\\Classes\\AppUserModelId\\{ID}"), format!("Software\\Classes\\CLSID\\{CLASS_NAME}")] {
        unsafe {
            let _ = RegDeleteTreeW(HKEY_CURRENT_USER, &HSTRING::from(k));
        }
    }
}

/// Whether Windows' lock screen is up in this session. Where Windows doesn't say, it isn't.
pub fn locked() -> bool {
    let (mut b, mut n) = (windows::core::PWSTR::null(), 0u32);
    unsafe {
        if WTSQuerySessionInformationW(None, WTS_CURRENT_SESSION, WTSSessionInfoEx, &mut b, &mut n).is_err()
            || b.is_null()
        {
            return false;
        }
        let x = &*(b.0 as *const WTSINFOEXW);
        let r = n as usize >= size_of::<WTSINFOEXW>()
            && x.Level == 1
            && x.Data.WTSInfoExLevel1.SessionFlags == WTS_SESSIONSTATE_LOCK as i32;
        WTSFreeMemory(b.0 as _);
        r
    }
}

/// What Windows still has in its list, for tests.
#[cfg(feature = "lab")]
pub fn listed() -> serde_json::Value {
    (|| -> windows::core::Result<_> {
        let h = ToastNotificationManager::History()?.GetHistoryWithId(&HSTRING::from(ID))?;
        Ok(json!(h
            .into_iter()
            .map(|t| t.Content().and_then(|c| c.GetXml()).map(|x| x.to_string()).unwrap_or_default())
            .collect::<Vec<_>>()))
    })()
    .unwrap_or_else(|e| json!(e.to_string()))
}

#[cfg(feature = "lab")]
pub fn click(args: &str, typed: Option<String>) -> serde_json::Value {
    // The way Windows does it: from outside, through the class it was told about.
    use windows::core::w;
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        let r = (|| -> windows::core::Result<()> {
            let c: INotificationActivationCallback = CoCreateInstance(&CLASS, None, CLSCTX_LOCAL_SERVER)?;
            let (k, v) = (wide("r"), wide(typed.as_deref().unwrap_or("")));
            let d = [NOTIFICATION_USER_INPUT_DATA { Key: PCWSTR(k.as_ptr()), Value: PCWSTR(v.as_ptr()) }];
            let a = args.replace("RUN", RUN.get().map_or("", |r| r));
            c.Activate(w!("com.urujlabs.linkwand"), &HSTRING::from(a), if typed.is_some() { &d } else { &[] })
        })();
        json!(r.err().map(|e| e.to_string()))
    }
}

/// Uses a notification the way a person does, through what Windows shows on the screen. For tests.
#[cfg(feature = "lab")]
pub fn hand(what: &str, arg: &str) -> serde_json::Value {
    use linkwand_core::input::Input;
    use windows::core::{w, BSTR};
    use windows::Win32::UI::{Accessibility::*, WindowsAndMessaging::*};
    let press = |keys: &[u16]| {
        for k in keys {
            super::keys::send(&[Input::Key(*k, true)]);
        }
        for k in keys.iter().rev() {
            super::keys::send(&[Input::Key(*k, false)]);
        }
    };
    let wait = |ms| std::thread::sleep(Duration::from_millis(ms));
    match what {
        "center" => {
            press(&[0x5B, 0x4E]);
            wait(2500)
        }
        "key" => {
            press(&[arg.parse().unwrap_or(0)]);
            wait(900);
            return json!("pressed");
        }
        _ => {}
    }
    let r = (|| -> windows::core::Result<serde_json::Value> {
        unsafe {
            let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
            let a: IUIAutomation = CoCreateInstance(&CUIAutomation8, None, CLSCTX_ALL)?;
            let parts = || -> windows::core::Result<Vec<(i32, String, IUIAutomationElement)>> {
                let mut out = vec![];
                let mut h = HWND::default();
                while let Ok(n) = FindWindowExW(None, Some(h), w!("Windows.UI.Core.CoreWindow"), None) {
                    if n.is_invalid() {
                        break;
                    }
                    h = n;
                    let t = super::shot::title(h);
                    if !t.to_lowercase().contains("notification") {
                        continue;
                    }
                    let e = a.ElementFromHandle(h)?;
                    let l = e.FindAll(TreeScope_Descendants, &a.CreateTrueCondition()?)?;
                    for i in 0..l.Length()? {
                        let x = l.GetElement(i)?;
                        out.push((
                            x.CurrentControlType().unwrap_or_default().0,
                            x.CurrentName().unwrap_or_default().to_string(),
                            x,
                        ))
                    }
                }
                Ok(out)
            };
            let mut l = parts()?;
            for _ in 0..30 {
                if l.len() > 3 {
                    break;
                }
                wait(150);
                l = parts()?;
            }
            let all = |l: &[(i32, String, IUIAutomationElement)]| {
                json!(l
                    .iter()
                    .filter(|x| !x.1.is_empty() || x.0 == UIA_EditControlTypeId.0)
                    .map(|x| format!("{} {} [{}]", x.0, x.1, x.2.CurrentAutomationId().unwrap_or_default()))
                    .collect::<Vec<_>>())
            };
            let click = |e: &IUIAutomationElement| -> windows::core::Result<()> {
                let r = e.CurrentBoundingRectangle()?;
                SetCursorPos((r.left + r.right) / 2, (r.top + r.bottom) / 2)?;
                wait(250);
                super::keys::send(&[Input::Button(0, true)]);
                wait(60);
                super::keys::send(&[Input::Button(0, false)]);
                Ok(())
            };
            Ok(match what {
                "type" => match l.iter().find(|x| x.0 == UIA_EditControlTypeId.0) {
                    Some(x) => {
                        click(&x.2)?;
                        wait(300);
                        if let Ok(p) = x.2.GetCurrentPatternAs::<IUIAutomationValuePattern>(UIA_ValuePatternId) {
                            p.SetValue(&BSTR::from(arg))?
                        }
                        json!("typed")
                    }
                    None => json!({"no box": all(&l)}),
                },
                "press" => match l.iter().find(|x| x.0 == UIA_ButtonControlTypeId.0 && x.1.starts_with(arg)) {
                    Some(x) => {
                        click(&x.2)?;
                        json!(format!("pressed {}", x.1))
                    }
                    None => json!({"no button": all(&l)}),
                },
                "over" => match l.iter().find(|x| x.1.contains(arg)) {
                    Some(x) => {
                        let r = x.2.CurrentBoundingRectangle()?;
                        SetCursorPos((r.left + r.right) / 2, (r.top + r.bottom) / 2)?;
                        wait(900);
                        all(&parts()?)
                    }
                    None => json!({"not there": all(&l)}),
                },
                _ => all(&l),
            })
        }
    })();
    r.unwrap_or_else(|e| json!({"err": e.to_string()}))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn nothing_from_outside_gets_into_the_markup() {
        let p = Pop {
            n: 3,
            title: "<b>\"A&B\"".into(),
            text: "one\ntwo </text><action/>\u{1}".into(),
            app: "Chat".into(),
            reply: Some("Reply\"".into()),
            quick: vec!["Yes".into(), "No".into()],
            acts: vec![("a1".into(), "Read".into()), ("a2".into(), "Mute".into())],
            code: Some("123456".into()),
            ..Default::default()
        };
        let x = xml(&p, "ab-3", None, None);
        assert!(
            !x.contains("<b>") && !x.contains("</text><action/>") && !x.contains('\u{1}') && x.contains("one&#10;two")
        );
        assert_eq!(x.matches("<action ").count(), 5, "Windows takes five buttons at most");
        let d = XmlDocument::new().unwrap();
        d.LoadXml(&HSTRING::from(x)).unwrap();
    }
}
