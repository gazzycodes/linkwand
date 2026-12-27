//! Point to grab, on the PC's side: shows the markers for the phone's camera, and finds out what is at the place it points to.
use super::{front, shell, shot::{self, Area}};
use anyhow::{bail, Context, Result};
use serde_json::{json, Value};
use sidekick_core::marks;
use std::path::{Path, PathBuf};
use std::sync::{mpsc, Mutex, OnceLock};
use windows::core::{w, Interface, BSTR};
use windows::Win32::{Foundation::*, Graphics::Gdi::*, System::{Com::*, LibraryLoader::GetModuleHandleW, Ole::*, Threading::*, Variant::*}, UI::{Accessibility::*, Shell::*, WindowsAndMessaging::*}};

// ---- the markers ----

enum Do { Show(bool), Quit }
static TX: OnceLock<Mutex<mpsc::Sender<Do>>> = OnceLock::new();

/// Windows that are only a picture: always on top, clicks go through, never in front of the keyboard.
pub struct Sprite { pub h: HWND }
impl Sprite {
    pub fn new(x: i32, y: i32, w: i32, h: i32) -> Result<Sprite> {
        unsafe {
            let i = GetModuleHandleW(None)?; let c = w!("SidekickLight"); extern "system" fn proc(h: HWND, m: u32, a: WPARAM, b: LPARAM) -> LRESULT { unsafe { DefWindowProcW(h, m, a, b) } }
            RegisterClassW(&WNDCLASSW { lpfnWndProc: Some(proc), hInstance: i.into(), lpszClassName: c, ..Default::default() });
            Ok(Sprite { h: CreateWindowExW(WS_EX_LAYERED | WS_EX_TRANSPARENT | WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE, c, w!(""), WS_POPUP, x, y, w, h, None, None, Some(i.into()), None)? })
        }
    }
    /// `px` holds blue, green, red, alpha for each pixel, colours already multiplied by alpha.
    pub fn draw(&self, x: i32, y: i32, w: i32, h: i32, px: &[u8]) -> Result<()> {
        unsafe {
            let s = GetDC(None); let dc = CreateCompatibleDC(Some(s)); let bi = BITMAPINFO { bmiHeader: BITMAPINFOHEADER { biSize: 40, biWidth: w, biHeight: -h, biPlanes: 1, biBitCount: 32, ..Default::default() }, ..Default::default() };
            let mut p = std::ptr::null_mut(); let b = CreateDIBSection(Some(s), &bi, DIB_RGB_COLORS, &mut p, None, 0); if b.is_err() || p.is_null() { let _ = DeleteDC(dc); ReleaseDC(None, s); bail!("no picture possible") } let b = b?;
            std::ptr::copy_nonoverlapping(px.as_ptr(), p as *mut u8, (w * h * 4) as usize); let old = SelectObject(dc, b.into());
            let f = BLENDFUNCTION { BlendOp: AC_SRC_OVER as u8, BlendFlags: 0, SourceConstantAlpha: 255, AlphaFormat: AC_SRC_ALPHA as u8 };
            let r = UpdateLayeredWindow(self.h, Some(s), Some(&POINT { x, y }), Some(&SIZE { cx: w, cy: h }), Some(dc), Some(&POINT::default()), COLORREF(0), Some(&f), ULW_ALPHA);
            SelectObject(dc, old); let _ = DeleteObject(b.into()); let _ = DeleteDC(dc); ReleaseDC(None, s); r?; Ok(())
        }
    }
    pub fn show(&self) { unsafe { let _ = SetWindowPos(self.h, Some(HWND_TOPMOST), 0, 0, 0, 0, SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_SHOWWINDOW); } }
}
impl Drop for Sprite { fn drop(&mut self) { unsafe { let _ = DestroyWindow(self.h); } } }

/// Dark parts are deep blue and light parts a cool white: strong contrast for a camera, still easy on the eye.
fn picture(id: usize, unit: i32) -> Vec<u8> {
    let s = unit * 8; let r = unit as f32 * 0.9; let mut v = vec![0u8; (s * s * 4) as usize];
    for y in 0..s { for x in 0..s {
        let c = if marks::light(id, (x / unit) as usize, (y / unit) as usize) { [255u8, 248, 226] } else { [38, 14, 6] };
        // Rounded outer corners.
        let (fx, fy) = (x as f32 + 0.5, y as f32 + 0.5); let e = s as f32; let (dx, dy) = ((r - fx).max(fx - (e - r)).max(0.0), (r - fy).max(fy - (e - r)).max(0.0)); let a = (r - (dx * dx + dy * dy).sqrt() + 0.5).clamp(0.0, 1.0);
        let i = ((y * s + x) * 4) as usize; for k in 0..3 { v[i + k] = (c[k] as f32 * a) as u8 } v[i + 3] = (255.0 * a) as u8;
    } }
    v
}

fn painter() -> mpsc::Sender<Do> {
    TX.get_or_init(|| {
        let (tx, rx) = mpsc::channel(); std::thread::spawn(move || {
            let mut up: Vec<Sprite> = vec![];
            loop {
                match rx.recv_timeout(std::time::Duration::from_millis(if up.is_empty() { 3_600_000 } else { 15 })) {
                    Ok(Do::Show(true)) if up.is_empty() => for (n, a) in shot::monitors().iter().enumerate() { for m in marks::place(n, a.w, a.h) { let (x, y, s) = (a.x + m.x, a.y + m.y, m.unit * 8); if let Ok(w) = Sprite::new(x, y, s, s) { if w.draw(x, y, s, s, &picture(m.id, m.unit)).is_ok() { w.show(); up.push(w) } } } },
                    Ok(Do::Show(true)) => for w in &up { w.show() },
                    Ok(Do::Show(false)) => up.clear(),
                    Ok(Do::Quit) | Err(mpsc::RecvTimeoutError::Disconnected) => return,
                    Err(_) => {}
                }
                let mut m = MSG::default(); while unsafe { PeekMessageW(&mut m, None, 0, 0, PM_REMOVE) }.as_bool() { unsafe { DispatchMessageW(&m); } }
            }
        }); Mutex::new(tx)
    }).lock().unwrap().clone()
}

pub fn aim(on: bool) -> Result<Value> {
    let _ = painter().send(Do::Show(on)); if !on { return Ok(json!({})) }
    let m: Vec<Value> = shot::monitors().iter().enumerate().map(|(n, a)| json!({"n": n, "w": a.w, "h": a.h, "scale": shot::dpi(a), "marks": marks::place(n, a.w, a.h).iter().map(|m| json!({"id": m.id, "x": m.x + m.unit, "y": m.y + m.unit, "s": m.unit * 6})).collect::<Vec<_>>()})).collect();
    Ok(json!({"monitors": m, "windows": shot::list()}))
}
#[allow(unused)] pub fn quit() { let _ = painter().send(Do::Quit); }

// ---- what is there ----

/// `{m: monitor, x, y}` in that monitor's pixels, turned into a place on the whole desktop.
fn spot(v: &Value) -> Result<(i32, i32, Area)> { let m = shot::monitors(); let a = *m.get(v["m"].as_u64().unwrap_or(0) as usize).context("No such monitor")?; let (x, y) = (v["x"].as_f64().context("no place")?, v["y"].as_f64().context("no place")?); Ok((a.x + (x as i32).clamp(0, a.w - 1), a.y + (y as i32).clamp(0, a.h - 1), a)) }

fn under(x: i32, y: i32) -> Option<HWND> { shot::windows().into_iter().find(|h| shot::bounds(*h).has(x, y)) }

fn com<T>(f: impl FnOnce() -> Result<T> + Send) -> Result<T> where T: Send { std::thread::scope(|s| s.spawn(|| unsafe { let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED); let r = f(); CoUninitialize(); r }).join().unwrap_or_else(|_| bail!("couldn't look there"))) }

fn file(p: &Path) -> Value { json!({"kind": if p.is_dir() { "folder" } else { "file" }, "path": p, "name": p.file_name().map(|n| n.to_string_lossy()), "size": std::fs::metadata(p).map(|m| m.len()).unwrap_or(0)}) }

/// The folder an Explorer window shows, and what is selected in it.
fn explorer(h: HWND) -> Option<(PathBuf, Vec<PathBuf>)> {
    unsafe {
        let ws: IShellWindows = CoCreateInstance(&ShellWindows, None, CLSCTX_ALL).ok()?; let n = ws.Count().ok()?; let mut found = vec![];
        for i in 0..n {
            let Ok(d) = ws.Item(&VARIANT::from(i)) else { continue }; let Ok(b) = d.cast::<IWebBrowserApp>() else { continue }; if b.HWND().ok().map(|x| x.0) != Some(h.0 as isize) { continue }
            let Ok(sp) = d.cast::<IServiceProvider>() else { continue }; let Ok(sb) = sp.QueryService::<IShellBrowser>(&SID_STopLevelBrowser) else { continue }; let Ok(view) = sb.QueryActiveShellView() else { continue };
            let shown = view.GetWindow().map(|w| IsWindowVisible(w).as_bool()).unwrap_or(false); let Ok(fv) = view.cast::<IFolderView2>() else { continue };
            let folder = fv.GetFolder::<IPersistFolder2>().ok().and_then(|p| p.GetCurFolder().ok()).and_then(|id| { let mut b = [0u16; 1024]; let ok = SHGetPathFromIDListEx(id, &mut b, GPFIDL_DEFAULT).as_bool(); CoTaskMemFree(Some(id as _)); ok.then(|| PathBuf::from(String::from_utf16_lossy(&b[..b.iter().position(|c| *c == 0).unwrap_or(0)]))) }).filter(|p| p.is_dir());
            let mut sel = vec![]; if let Ok(items) = fv.Items::<IShellItemArray>(SVGIO_SELECTION) { for k in 0..items.GetCount().unwrap_or(0).min(200) { if let Ok(p) = items.GetItemAt(k).and_then(|i| i.GetDisplayName(SIGDN_FILESYSPATH)) { if let Ok(s) = p.to_string() { sel.push(PathBuf::from(s)) } CoTaskMemFree(Some(p.0 as _)) } } }
            if let Some(f) = folder { found.push((shown, f, sel)) }
        }
        // Windows 11 tabs share one window. The visible one is meant.
        found.sort_by_key(|f| !f.0); found.into_iter().next().map(|f| (f.1, f.2))
    }
}

fn uia() -> Result<IUIAutomation> { unsafe { Ok(CoCreateInstance(&CUIAutomation, None, CLSCTX_ALL)?) } }

/// The name of the icon or row at a place.
fn item_at(x: i32, y: i32) -> Option<String> {
    unsafe {
        let a = uia().ok()?; let mut e = a.ElementFromPoint(POINT { x, y }).ok()?; let w = a.ControlViewWalker().ok()?;
        for _ in 0..6 { let t = e.CurrentControlType().ok()?; if t == UIA_ListItemControlTypeId || t == UIA_DataItemControlTypeId || t == UIA_TreeItemControlTypeId { return e.CurrentName().ok().map(|n| n.to_string()).filter(|n| !n.is_empty()) } e = w.GetParentElement(&e).ok()? }
        None
    }
}

/// Explorer may hide endings, so `Report` can mean `Report.pdf`.
fn named(dirs: &[PathBuf], n: &str) -> Option<PathBuf> {
    for d in dirs { let p = d.join(n); if p.exists() { return Some(p) } }
    let l = n.to_lowercase(); for d in dirs { for e in std::fs::read_dir(d).into_iter().flatten().flatten() { let p = e.path(); if p.file_stem().is_some_and(|s| s.to_string_lossy().to_lowercase() == l) { return Some(p) } } } None
}

const BROWSERS: [&str; 9] = ["chrome", "msedge", "firefox", "brave", "opera", "vivaldi", "arc", "zen", "chromium"];

/// The address in a browser's address bar, read the way a screen reader would.
fn address(h: HWND) -> Option<String> {
    unsafe {
        let a = uia().ok()?; let root = a.ElementFromHandle(h).ok()?;
        // Pages bring their own text fields, so look for the first one that holds an address, near the top.
        let c = a.CreatePropertyCondition(UIA_ControlTypePropertyId, &VARIANT::from(UIA_EditControlTypeId.0)).ok()?; let top = shot::bounds(h).y; let list = root.FindAll(TreeScope_Descendants, &c).ok()?;
        for i in 0..list.Length().ok()?.min(12) {
            let e = list.GetElement(i).ok()?; let r = e.CurrentBoundingRectangle().unwrap_or_default(); if r.top - top > 220 { continue }
            let Ok(p) = e.GetCurrentPatternAs::<IUIAutomationValuePattern>(UIA_ValuePatternId) else { continue }; let v = p.CurrentValue().ok()?.to_string(); let v = v.trim();
            if v.is_empty() || v.contains(' ') || !v.contains('.') && !v.contains("localhost") { continue }
            let u = if v.contains("://") { v.to_string() } else { format!("https://{v}") }; if sidekick_core::engine::web(&u) { return Some(u) }
        }
        None
    }
}

/// Word, Excel and PowerPoint tell where the open document lives.
fn office(exe: &str) -> Option<PathBuf> {
    let (id, doc) = match exe { "winword" => (w!("Word.Application"), "ActiveDocument"), "excel" => (w!("Excel.Application"), "ActiveWorkbook"), "powerpnt" => (w!("PowerPoint.Application"), "ActivePresentation"), _ => return None };
    unsafe {
        let c = CLSIDFromProgID(id).ok()?; let mut u = None; GetActiveObject(&c, None, &mut u).ok()?; let d: IDispatch = u?.cast().ok()?;
        let get = |d: &IDispatch, n: &str| -> Option<VARIANT> { let w = front::wide(n); let mut id = 0; d.GetIDsOfNames(&windows::core::GUID::zeroed(), &windows::core::PCWSTR(w.as_ptr()), 1, 0x0400, &mut id).ok()?; let mut r = VARIANT::default(); let p = DISPPARAMS::default(); d.Invoke(id, &windows::core::GUID::zeroed(), 0x0400, DISPATCH_PROPERTYGET, &p, Some(&mut r), None, None).ok()?; Some(r) };
        let doc = get(&d, doc)?; let doc: IDispatch = IDispatch::try_from(&doc).ok()?; let n: BSTR = BSTR::try_from(&get(&doc, "FullName")?).ok()?; let p = PathBuf::from(n.to_string()); p.is_file().then_some(p)
    }
}

/// Many apps are started with the file they show.
fn started_with(h: HWND) -> Vec<PathBuf> {
    let line = (|| unsafe {
        let mut pid = 0; GetWindowThreadProcessId(h, Some(&mut pid)); let p = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid).ok()?;
        #[link(name = "ntdll")] extern "system" { fn NtQueryInformationProcess(p: HANDLE, class: u32, out: *mut u8, n: u32, got: *mut u32) -> i32; }
        let mut b = vec![0u8; 66000]; let mut n = 0; let r = NtQueryInformationProcess(p, 60, b.as_mut_ptr(), b.len() as u32, &mut n); let _ = CloseHandle(p); if r < 0 { return None }
        // A counted string: its length in bytes, then a pointer into this same buffer.
        let l = u16::from_le_bytes([b[0], b[1]]) as usize; let s: Vec<u16> = b[16..16 + l].chunks_exact(2).map(|c| u16::from_le_bytes([c[0], c[1]])).collect(); Some(s)
    })();
    let Some(mut l) = line else { return vec![] }; l.push(0); let mut n = 0;
    unsafe { let a = CommandLineToArgvW(windows::core::PCWSTR(l.as_ptr()), &mut n); if a.is_null() { return vec![] } let v = (1..n as usize).filter_map(|i| (*a.add(i)).to_string().ok()).map(PathBuf::from).filter(|p| p.is_absolute() && p.is_file()).collect(); LocalFree(Some(HLOCAL(a as _))); v }
}

/// Windows keeps a shortcut to every file opened lately. A title like "Report.pdf - Reader" leads to the right one.
fn recent(title: &str) -> Option<PathBuf> {
    let dir = shell::known("recent")?; let t = title.to_lowercase(); let mut all: Vec<_> = std::fs::read_dir(dir).ok()?.flatten().filter_map(|e| { let n = e.file_name().to_string_lossy().to_string(); let n = n.strip_suffix(".lnk")?.to_string(); Some((e.metadata().ok()?.modified().ok()?, n, e.path())) }).collect(); all.sort_by(|a, b| b.0.cmp(&a.0));
    all.into_iter().take(150).filter(|(_, n, _)| n.len() > 2 && t.contains(&n.to_lowercase())).find_map(|(_, _, p)| shell::target(&p).filter(|p| p.is_file()))
}

/// The page's own title, without the browser's name and, in Edge, without the profile and the count of other tabs.
fn page_name(t: &str) -> String {
    let mut n = t.rsplit_once(" - ").map(|x| x.0).unwrap_or(t); let extra = |p: &str| matches!(p, "Personal" | "Work" | "InPrivate" | "School") || p.strip_prefix("Profile ").is_some_and(|d| d.parse::<u32>().is_ok());
    if let Some((a, b)) = n.rsplit_once(" - ") { if extra(b) { n = a } }
    if let Some((a, b)) = n.rsplit_once(" and ") { if b.ends_with(" more page") || b.ends_with(" more pages") { n = a } }
    n.trim().to_string()
}
#[cfg(test)] #[test] fn names_of_pages() { for (t, n) in [("Example Domain - Profile 1 - Microsoft\u{200b} Edge", "Example Domain"), ("A - B - Google Chrome", "A - B"), ("News and 3 more pages - Personal - Microsoft\u{200b} Edge", "News"), ("Mail", "Mail")] { assert_eq!(page_name(t), n) } }

pub fn grab(v: &Value) -> Result<Value> {
    let (x, y, area) = spot(v)?; com(move || {
        let Some(h) = under(x, y) else {
            // Nothing but the desktop there: an icon, or the wallpaper.
            if let Some(p) = item_at(x, y).and_then(|n| named(&shell::desktops(), &n)) { return Ok(json!({"title": p.file_name().map(|n| n.to_string_lossy()), "app": "Desktop", "items": [file(&p)]})) }
            return Ok(json!({"title": "Desktop", "app": "Desktop", "items": [], "shot": {"m": v["m"], "x": 0, "y": 0, "w": area.w, "h": area.h}}))
        };
        let (exe, app) = front::app(h); let title = shot::title(h); let mut items: Vec<Value> = vec![];
        if exe == "explorer" {
            if let Some((dir, sel)) = explorer(h) {
                match item_at(x, y).and_then(|n| named(&[dir.clone()], &n)) {
                    // Pointing at one of several selected files means all of them.
                    Some(p) if sel.len() > 1 && sel.contains(&p) => items.extend(sel.iter().map(|p| file(p))),
                    Some(p) => items.push(file(&p)), None if !sel.is_empty() => items.extend(sel.iter().map(|p| file(p))), None => items.push(file(&dir)),
                }
            }
        } else if BROWSERS.contains(&exe.as_str()) { if let Some(u) = address(h) { items.push(json!({"kind": "page", "url": u, "name": page_name(&title)})) } }
        else {
            let mut f: Vec<PathBuf> = office(&exe).into_iter().collect(); let t = title.to_lowercase();
            if f.is_empty() { f.extend(started_with(h).into_iter().filter(|p| p.file_stem().is_some_and(|s| t.contains(&s.to_string_lossy().to_lowercase())))) }
            if f.is_empty() { f.extend(recent(&title)) }
            items.extend(f.iter().take(1).map(|p| file(p)));
        }
        Ok(json!({"title": title, "app": app, "exe": exe, "items": items, "window": h.0 as isize}))
    })
}

/// Where a thrown file should land: the Explorer window or the desktop at that place.
pub fn folder_at(v: &Value) -> Option<PathBuf> { let (x, y, _) = spot(v).ok()?; com(move || Ok(match under(x, y) { Some(h) if front::app(h).0 == "explorer" => explorer(h).map(|e| e.0), Some(_) => None, None => shell::known("desktop") })).ok()? }

/// The picture of one window from the list, or of a part of a monitor.
pub fn portrait(v: &Value) -> Result<(Value, Vec<u8>)> {
    let i = match v["window"].as_i64() { Some(h) => { let h = HWND(h as _); if !shot::windows().contains(&h) { bail!("That window is gone") } shot::window(h)? } None => { let m = shot::monitors(); let a = m.get(v["m"].as_u64().unwrap_or(0) as usize).context("No such monitor")?; shot::screen(*a)? } };
    Ok((json!({"w": i.width(), "h": i.height()}), shot::jpeg(&i, v["max"].as_u64().unwrap_or(4000) as u32, 90)?))
}
