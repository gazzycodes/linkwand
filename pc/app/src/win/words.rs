//! The words in a window: what is selected, else what the app says it shows, else what Windows can read off a picture
//! of it. Nothing of it is kept or written down here. It goes to the phone that asked.
use super::{
    aim::{com, spot, uia, under},
    shot,
};
use anyhow::{bail, Context, Result};
use serde_json::{json, Value};
use std::time::Duration;
use windows::Win32::{
    Foundation::*,
    UI::{Accessibility::*, WindowsAndMessaging::*},
};

const MOST: i32 = 60_000;

pub fn read(v: &Value) -> Result<Value> {
    let (h, at) = match v["window"].as_i64() {
        Some(w) => {
            let h = HWND(w as _);
            if !shot::windows().contains(&h) {
                bail!("That window is gone")
            }
            (h, spot(v).ok().map(|s| (s.0, s.1)))
        }
        None => {
            let (x, y, _) = spot(v)?;
            (under(x, y).context("No window there")?, Some((x, y)))
        }
    };
    if shot::shut(h) {
        bail!(shot::SHUT)
    }
    let w = h.0 as isize;
    if v["how"] == "points" {
        return com(move || Ok(between(HWND(w as _)))).map(|t| json!({"text": t.unwrap_or_default(), "how": "points"}));
    }
    // Some apps need many seconds to say what they show. Windows reads the picture meanwhile, so nobody waits for them.
    let (tx, rx) = std::sync::mpsc::channel();
    let seen = {
        let p = shot::window(h)?;
        std::thread::spawn(move || see(p))
    };
    if v["how"] != "seen" {
        std::thread::spawn(move || {
            let _ = tx.send(edit(HWND(w as _), at).or_else(|| com(move || Ok(told(HWND(w as _), at))).ok().flatten()));
        });
        if let Ok(Some(a)) = rx.recv_timeout(Duration::from_millis(1800)) {
            return Ok(a);
        }
    }
    // An app that was busy at first may be able to answer now, and what it says is exact.
    if v["how"] != "seen" {
        if let Some(a) = edit(HWND(w as _), at) {
            return Ok(a);
        }
    }
    let seen = seen.join().unwrap_or_else(|_| bail!("Couldn't read that picture"));
    // The page's own words are exact and in any language, but can hold much that isn't on the screen. What the picture
    // shows decides.
    if v["how"] != "seen" {
        let n = |t: &str| t.chars().filter(|c| c.is_alphanumeric()).count();
        if let Some(t) = com(move || Ok(between(HWND(w as _)))).ok().flatten().filter(|t| match &seen {
            Ok((s, _)) => n(t) * 2 >= n(s) && n(t) <= n(s) * 5 / 2 + 60,
            Err(_) => n(t) > 2,
        }) {
            return Ok(json!({"text": t, "how": "app"}));
        }
    }
    let (text, lang) = seen?;
    if text.trim().is_empty() {
        bail!("No words found there")
    }
    Ok(json!({"text": text, "how": "seen", "lang": lang}))
}

/// Dots that stand for a password say how long it is, so they go too, on a line of their own or right beside other
/// words.
fn clean(t: String) -> String {
    let dot = |c: char| matches!(c, '\u{2022}' | '\u{25cf}' | '\u{2219}');
    let t = t.replace("\r\n", "\n").replace('\r', "\n").replace('\u{fffc}', "");
    let only = |l: &str| {
        let l = l.trim();
        l.chars().count() > 2 && l.chars().all(|c| dot(c) || c == '*' || c == ' ')
    };
    let mut o: Vec<String> = vec![];
    for l in t.split('\n').filter(|l| !only(l)) {
        let mut line = String::new();
        let mut run = String::new();
        for c in l.chars().chain(['\n']) {
            if dot(c) {
                run.push(c);
                continue;
            }
            if run.chars().count() < 3 {
                line.push_str(&run)
            }
            run.clear();
            line.push(c)
        }
        let line = line.trim_end().to_string();
        if !(line.trim().is_empty() && o.last().is_none_or(|x| x.trim().is_empty())) {
            o.push(line)
        }
    }
    o.join("\n").trim().to_string()
}

#[cfg(test)]
#[test]
fn tidy() {
    assert_eq!(clean("a\r\n\r\n\r\nb\n\u{2022}\u{2022}\u{2022}\u{2022}\n* one\n***\nc ".into()), "a\n\nb\n* one\nc");
    assert_eq!(clean("\u{25cf}\u{25cf}\u{25cf}\u{25cf}a field\n\u{2022} one".into()), "a field\n\u{2022} one");
    assert_eq!(icons("o\nFile Edit\n@\n7\nx\n\u{5b57}\nA good line"), "File Edit\n7\n\u{5b57}\nA good line")
}

/// Small pictures on buttons get read as single letters. Digits and signs that are words by themselves stay.
fn icons(t: &str) -> String {
    t.lines()
        .filter(|l| {
            let mut c = l.trim().chars();
            match (c.next(), c.next()) {
                (Some(a), None) => a.is_numeric() || a as u32 > 0x2e7f,
                (None, _) => false,
                _ => true,
            }
        })
        .collect::<Vec<_>>()
        .join("\n")
}

/// The plain text fields of older apps answer at once: what is selected in them, else all of it.
fn edit(h: HWND, at: Option<(i32, i32)>) -> Option<Value> {
    unsafe {
        let ask = |w: HWND, m: u32, a: usize, b: isize| {
            let mut r = 0usize;
            (SendMessageTimeoutW(w, m, WPARAM(a), LPARAM(b), SMTO_ABORTIFHUNG, 400, Some(&mut r)).0 != 0).then_some(r)
        };
        let mut i = GUITHREADINFO { cbSize: size_of::<GUITHREADINFO>() as u32, ..Default::default() };
        let own = GetWindowThreadProcessId(h, None);
        let mut l = vec![];
        if GetForegroundWindow() == h && GetGUIThreadInfo(own, &mut i).is_ok() {
            l.push(i.hwndFocus)
        }
        if let Some((x, y)) = at {
            l.push(WindowFromPoint(POINT { x, y }))
        }
        for w in l {
            if w.is_invalid() || GetAncestor(w, GA_ROOT) != h {
                continue;
            }
            let mut n = [0u16; 64];
            let k = GetClassNameW(w, &mut n) as usize;
            let n = String::from_utf16_lossy(&n[..k]).to_lowercase();
            if n != "edit" && !n.starts_with("richedit") {
                continue;
            }
            if GetWindowLongW(w, GWL_STYLE) as u32 & 0x20 != 0 || ask(w, 0xD2, 0, 0).unwrap_or(1) != 0 {
                continue;
            } // ES_PASSWORD, EM_GETPASSWORDCHAR
            let len = ask(w, WM_GETTEXTLENGTH, 0, 0)?.min(400_000);
            let mut b = vec![0u16; len + 1];
            let len = ask(w, WM_GETTEXT, b.len(), b.as_mut_ptr() as isize)?.min(len);
            b.truncate(len);
            // Rich fields count a line's end as one letter here and as two there, so only plain ones say what is
            // selected.
            if n == "edit" {
                let (mut s, mut e) = (0u32, 0u32);
                SendMessageTimeoutW(
                    w,
                    0xB0,
                    WPARAM(&mut s as *mut u32 as usize),
                    LPARAM(&mut e as *mut u32 as isize),
                    SMTO_ABORTIFHUNG,
                    400,
                    None,
                );
                let (s, e) = (s as usize, (e as usize).min(b.len()));
                if s < e {
                    let t = clean(String::from_utf16_lossy(&b[s..e]));
                    if !t.is_empty() {
                        return Some(json!({"text": t, "how": "selected"}));
                    }
                }
            } else {
                continue;
            }
            b.truncate(MOST as usize);
            let t = clean(String::from_utf16_lossy(&b));
            let mut r = RECT::default();
            let _ = GetWindowRect(w, &mut r);
            let (a, r) = (shot::bounds(h), shot::Area::of(r));
            if !t.is_empty() && r.w as i64 * r.h as i64 * 4 >= a.w as i64 * a.h as i64 {
                return Some(json!({"text": t, "how": "app"}));
            }
        }
        None
    }
}

unsafe fn joined(l: &IUIAutomationTextRangeArray) -> String {
    unsafe {
        let mut o: Vec<String> = vec![];
        let mut n = 0;
        for i in 0..l.Length().unwrap_or(0).min(2000) {
            if let Ok(t) = l.GetElement(i).and_then(|r| r.GetText(MOST - n)) {
                let t = t.to_string();
                n += t.encode_utf16().count() as i32;
                o.push(t);
                if n >= MOST {
                    break;
                }
            }
        }
        clean(o.join("\n"))
    }
}

/// Straight from the app: exact, and in any language. Never from a password field.
fn told(h: HWND, at: Option<(i32, i32)>) -> Option<Value> {
    unsafe {
        let a = uia().ok()?;
        let up = a.ControlViewWalker().ok()?;
        let secret = |e: &IUIAutomationElement| e.CurrentIsPassword().map(|b| b.as_bool()).unwrap_or(true);
        let text = |e: &IUIAutomationElement| e.GetCurrentPatternAs::<IUIAutomationTextPattern>(UIA_TextPatternId).ok();
        let mut from: Vec<IUIAutomationElement> = vec![];
        // Where the cursor is, when that is in this window, then the place aimed at, each with what it lies in.
        let mut first = vec![];
        if GetAncestor(GetForegroundWindow(), GA_ROOT) == h {
            first.extend(a.GetFocusedElement().ok())
        }
        if let Some((x, y)) = at {
            if GetAncestor(WindowFromPoint(POINT { x, y }), GA_ROOT) == h {
                first.extend(a.ElementFromPoint(POINT { x, y }).ok())
            }
        }
        // With the cursor in a password field, what is selected is the password.
        let hidden = first.iter().any(secret);
        for e in first {
            let mut e = Some(e);
            for _ in 0..14 {
                let Some(x) = e else { break };
                if secret(&x) {
                    break;
                }
                if text(&x).is_some() {
                    from.push(x.clone())
                }
                e = up.GetParentElement(&x).ok()
            }
        }
        for e in from.iter().filter(|_| !hidden) {
            if let Some(t) = text(e).and_then(|t| t.GetSelection().ok()).map(|l| joined(&l)).filter(|t| !t.is_empty()) {
                return Some(json!({"text": t, "how": "selected"}));
            }
        }
        // Chrome, Edge and all apps built from them go through the whole page for this, and stand still meanwhile, up
        // to 20 seconds. Their picture is read instead.
        let mut n = [0u16; 32];
        let k = GetClassNameW(h, &mut n) as usize;
        if String::from_utf16_lossy(&n[..k]).starts_with("Chrome_WidgetWin") {
            return None;
        }
        if from.is_empty() {
            let c = a
                .CreatePropertyCondition(
                    UIA_IsTextPatternAvailablePropertyId,
                    &windows::Win32::System::Variant::VARIANT::from(true),
                )
                .ok()?;
            if let Ok(e) = a.ElementFromHandle(h).and_then(|r| r.FindFirst(TreeScope_Descendants, &c)) {
                if !secret(&e) {
                    from.push(e)
                }
            }
        }
        // The largest of them that is on the screen, so a small field doesn't stand for the whole window.
        let b = shot::bounds(h);
        let big = |e: &IUIAutomationElement| {
            e.CurrentBoundingRectangle()
                .map(|r| (r.right - r.left).max(0) as i64 * (r.bottom - r.top).max(0) as i64)
                .unwrap_or(0)
        };
        let e = from.iter().max_by_key(|e| big(e))?;
        if big(e) * 4 < b.w as i64 * b.h as i64 {
            return None;
        }
        let t = joined(&text(e)?.GetVisibleRanges().ok()?);
        if t.chars().filter(|c| c.is_alphanumeric()).count() < 3 {
            None
        } else {
            Some(json!({"text": t, "how": "app"}))
        }
    }
}

/// What lies between the first and the last thing on the screen of a page, in the page's own order.
fn between(h: HWND) -> Option<String> {
    unsafe {
        let mut n = [0u16; 32];
        let k = GetClassNameW(h, &mut n) as usize;
        if !String::from_utf16_lossy(&n[..k]).starts_with("Chrome_WidgetWin") {
            return None;
        }
        let a = uia().ok()?;
        let c = a
            .CreatePropertyCondition(
                UIA_ControlTypePropertyId,
                &windows::Win32::System::Variant::VARIANT::from(UIA_DocumentControlTypeId.0),
            )
            .ok()?;
        let d = a.ElementFromHandle(h).ok()?.FindFirst(TreeScope_Descendants, &c).ok()?;
        let r = d.CurrentBoundingRectangle().ok()?;
        let t = d.GetCurrentPatternAs::<IUIAutomationTextPattern>(UIA_TextPatternId).ok()?;
        let from = t.RangeFromPoint(POINT { x: r.left + 4, y: r.top + 4 }).ok()?;
        let to = t.RangeFromPoint(POINT { x: r.right - 24, y: r.bottom - 6 }).ok()?;
        from.MoveEndpointByRange(TextPatternRangeEndpoint_End, &to, TextPatternRangeEndpoint_End).ok()?;
        Some(clean(from.GetText(MOST).ok()?.to_string()))
    }
}

/// Windows' own reading of pictures. It works without the internet, in the languages this Windows has.
fn see(p: image::RgbImage) -> Result<(String, String)> {
    use windows::{
        Globalization::Language,
        Graphics::Imaging::*,
        Media::Ocr::OcrEngine,
        Storage::Streams::DataWriter,
        Win32::System::WinRT::{RoInitialize, RO_INIT_MULTITHREADED},
    };
    unsafe {
        let _ = RoInitialize(RO_INIT_MULTITHREADED);
    }
    let engine = OcrEngine::TryCreateFromUserProfileLanguages()
        .ok()
        .or_else(|| {
            let l = OcrEngine::AvailableRecognizerLanguages().ok()?;
            let n = l.Size().ok()?;
            (0..n).filter_map(|i| l.GetAt(i).ok()).find_map(|l: Language| OcrEngine::TryCreateFromLanguage(&l).ok())
        })
        .context("This Windows has no text recognition installed for your language. Settings, Time and language, Language adds it.")?;
    // Small letters are read much better when they are larger.
    let most = OcrEngine::MaxImageDimension().unwrap_or(2600);
    let big = p.width().max(p.height());
    let k = (most as f64 / big as f64).min(2.0);
    let p = if (k - 1.0).abs() > 0.05 {
        image::imageops::resize(
            &p,
            (p.width() as f64 * k) as u32,
            (p.height() as f64 * k) as u32,
            image::imageops::CatmullRom,
        )
    } else {
        p
    };
    let mut b = Vec::with_capacity((p.width() * p.height() * 4) as usize);
    for q in p.pixels() {
        b.extend_from_slice(&[q[2], q[1], q[0], 255])
    }
    let w = DataWriter::new()?;
    w.WriteBytes(&b)?;
    let bmp = SoftwareBitmap::CreateCopyFromBuffer(
        &w.DetachBuffer()?,
        BitmapPixelFormat::Bgra8,
        p.width() as i32,
        p.height() as i32,
    )?;
    let r = engine.RecognizeAsync(&bmp)?.join()?;
    let mut t = String::new();
    let l = r.Lines()?;
    for i in 0..l.Size()? {
        t.push_str(&l.GetAt(i)?.Text()?.to_string());
        t.push('\n')
    }
    Ok((icons(&clean(t)), engine.RecognizerLanguage()?.LanguageTag()?.to_string()))
}
