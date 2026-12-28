//! The words in a window: what is selected, else what the app says it shows, else what Windows can read off a picture of it.
//! Nothing of it is kept or written down here. It goes to the phone that asked.
use super::{aim::{com, spot, uia, under}, shot};
use anyhow::{bail, Context, Result};
use serde_json::{json, Value};
use windows::Win32::{Foundation::*, UI::{Accessibility::*, WindowsAndMessaging::*}};

const MOST: i32 = 60_000;

pub fn read(v: &Value) -> Result<Value> {
    let (h, at) = match v["window"].as_i64() { Some(w) => { let h = HWND(w as _); if !shot::windows().contains(&h) { bail!("That window is gone") } (h, spot(v).ok().map(|s| (s.0, s.1))) } None => { let (x, y, _) = spot(v)?; (under(x, y).context("No window there")?, Some((x, y))) } };
    if shot::shut(h) { bail!(shot::SHUT) } let w = h.0 as isize;
    if v["how"] != "seen" { if let Some(a) = com(move || Ok(told(HWND(w as _), at)))? { return Ok(a) } }
    let p = shot::window(h)?; let (text, lang) = std::thread::spawn(move || see(p)).join().unwrap_or_else(|_| bail!("Couldn't read that picture"))?;
    if text.trim().is_empty() { bail!("No words found there") } Ok(json!({"text": text, "how": "seen", "lang": lang}))
}

fn clean(t: String) -> String { t.replace('\r', "\n").replace("\n\n\n", "\n\n").replace('\u{fffc}', "").trim().to_string() }
unsafe fn joined(l: &IUIAutomationTextRangeArray) -> String { unsafe { let mut o: Vec<String> = vec![]; let mut n = 0; for i in 0..l.Length().unwrap_or(0).min(2000) { if let Ok(t) = l.GetElement(i).and_then(|r| r.GetText(MOST - n)) { let t = t.to_string(); n += t.encode_utf16().count() as i32; o.push(t); if n >= MOST { break } } } clean(o.join("\n")) } }

/// Straight from the app: exact, and in any language. Never from a password field.
fn told(h: HWND, at: Option<(i32, i32)>) -> Option<Value> {
    unsafe {
        let a = uia().ok()?; let up = a.ControlViewWalker().ok()?; let secret = |e: &IUIAutomationElement| e.CurrentIsPassword().map(|b| b.as_bool()).unwrap_or(true);
        let text = |e: &IUIAutomationElement| e.GetCurrentPatternAs::<IUIAutomationTextPattern>(UIA_TextPatternId).ok(); let mut from: Vec<IUIAutomationElement> = vec![];
        // Where the cursor is, when that is in this window, then the place aimed at, each with what it lies in.
        let mut first = vec![]; if GetAncestor(GetForegroundWindow(), GA_ROOT) == h { first.extend(a.GetFocusedElement().ok()) } if let Some((x, y)) = at { if GetAncestor(WindowFromPoint(POINT { x, y }), GA_ROOT) == h { first.extend(a.ElementFromPoint(POINT { x, y }).ok()) } }
        for e in first { let mut e = Some(e); for _ in 0..14 { let Some(x) = e else { break }; if secret(&x) { break } if text(&x).is_some() { from.push(x.clone()) } e = up.GetParentElement(&x).ok() } }
        for e in &from { if let Some(t) = text(e).and_then(|t| t.GetSelection().ok()).map(|l| joined(&l)).filter(|t| !t.is_empty()) { return Some(json!({"text": t, "how": "selected"})) } }
        if from.is_empty() { let c = a.CreatePropertyCondition(UIA_IsTextPatternAvailablePropertyId, &windows::Win32::System::Variant::VARIANT::from(true)).ok()?; if let Ok(e) = a.ElementFromHandle(h).and_then(|r| r.FindFirst(TreeScope_Descendants, &c)) { if !secret(&e) { from.push(e) } } }
        // The largest of them that is on the screen, so a small field doesn't stand for the whole window.
        let b = shot::bounds(h); let big = |e: &IUIAutomationElement| e.CurrentBoundingRectangle().map(|r| (r.right - r.left).max(0) as i64 * (r.bottom - r.top).max(0) as i64).unwrap_or(0);
        let e = from.iter().max_by_key(|e| big(e))?; if big(e) * 4 < b.w as i64 * b.h as i64 { return None }
        let t = joined(&text(e)?.GetVisibleRanges().ok()?); if t.chars().filter(|c| c.is_alphanumeric()).count() < 3 { None } else { Some(json!({"text": t, "how": "app"})) }
    }
}

/// Windows' own reading of pictures. It works without the internet, in the languages this Windows has.
fn see(p: image::RgbImage) -> Result<(String, String)> {
    use windows::{Globalization::Language, Graphics::Imaging::*, Media::Ocr::OcrEngine, Storage::Streams::DataWriter, Win32::System::WinRT::{RoInitialize, RO_INIT_MULTITHREADED}};
    unsafe { let _ = RoInitialize(RO_INIT_MULTITHREADED); }
    let engine = OcrEngine::TryCreateFromUserProfileLanguages().ok().or_else(|| { let l = OcrEngine::AvailableRecognizerLanguages().ok()?; let n = l.Size().ok()?; (0..n).filter_map(|i| l.GetAt(i).ok()).find_map(|l: Language| OcrEngine::TryCreateFromLanguage(&l).ok()) }).context("This Windows has no text recognition installed for your language. Settings, Time and language, Language adds it.")?;
    // Small letters are read much better when they are larger.
    let most = OcrEngine::MaxImageDimension().unwrap_or(2600); let big = p.width().max(p.height()); let k = (most as f64 / big as f64).min(2.0); let p = if (k - 1.0).abs() > 0.05 { image::imageops::resize(&p, (p.width() as f64 * k) as u32, (p.height() as f64 * k) as u32, image::imageops::CatmullRom) } else { p };
    let mut b = Vec::with_capacity((p.width() * p.height() * 4) as usize); for q in p.pixels() { b.extend_from_slice(&[q[2], q[1], q[0], 255]) }
    let w = DataWriter::new()?; w.WriteBytes(&b)?; let bmp = SoftwareBitmap::CreateCopyFromBuffer(&w.DetachBuffer()?, BitmapPixelFormat::Bgra8, p.width() as i32, p.height() as i32)?;
    let r = engine.RecognizeAsync(&bmp)?.join()?; let mut t = String::new(); let l = r.Lines()?; for i in 0..l.Size()? { t.push_str(&l.GetAt(i)?.Text()?.to_string()); t.push('\n') }
    Ok((t.trim().to_string(), engine.RecognizerLanguage()?.LanguageTag()?.to_string()))
}
