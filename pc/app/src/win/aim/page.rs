//! Browsers: which programs are one, and what the page they show is called.
use super::*;

pub(super) const BROWSERS: [&str; 9] =
    ["chrome", "msedge", "firefox", "brave", "opera", "vivaldi", "arc", "zen", "chromium"];

/// These take anyone who asks what they show for a screen reader, and offer to change how they work. So they are never
/// asked.
pub(super) const EDITORS: [&str; 7] =
    ["code", "code - insiders", "vscodium", "cursor", "windsurf", "azuredatastudio", "positron"];

/// The address of the page at a place, read the way a screen reader would. Two pages can stand side by side, and what
/// is in the address bar may be half typed, so the page itself is asked first.
pub(super) fn address(h: HWND, x: i32, y: i32) -> Option<String> {
    let a = uia().ok()?;
    let page = is(&a, UIA_DocumentControlTypeId).ok()?;
    let up = unsafe { a.CreateTreeWalker(&page) }.ok()?;
    if let Some(u) = shows(h, x, y).then(|| address_there(&a, &up, x, y)).flatten() {
        return Some(u);
    }
    let root = unsafe { a.ElementFromHandle(h) }.ok()?;
    let top = shot::bounds(h).y;
    for bar in all_in(&root, &is(&a, UIA_EditControlTypeId).ok()?, 12) {
        // The page's own text fields are not the address bar.
        if rect(&bar).top - top > 220 || unsafe { up.GetParentElement(&bar) }.is_ok() {
            continue;
        }
        let typed = value(&bar);
        if typed.is_empty() || typed.contains(' ') || !typed.contains('.') && !typed.contains("localhost") {
            continue;
        }
        let whole = if typed.contains("://") {
            Some(typed)
        } else {
            // Address bars hide whether it is http or https, but the page of the open tab knows.
            open_page(&root, &page, &typed).or(Some(format!("https://{typed}")))
        };
        if let Some(u) = whole.filter(|u| linkwand_core::engine::web(u)) {
            return Some(u);
        }
    }
    None
}

/// A page can hold other pages. The outermost one is what the address bar would say.
fn address_there(a: &IUIAutomation, up: &IUIAutomationTreeWalker, x: i32, y: i32) -> Option<String> {
    let mut e = unsafe { a.ElementFromPoint(POINT { x, y }).and_then(|e| up.NormalizeElement(&e)) }.ok();
    let mut found = None;
    for _ in 0..12 {
        let Some(page) = e else { break };
        let u = value(&page);
        if u.contains("://") && linkwand_core::engine::web(&u) {
            found = Some(u)
        }
        e = unsafe { up.GetParentElement(&page) }.ok()
    }
    found
}

/// The full address of the open page that the address bar shortened. With something half typed in the bar, the page that
/// is there counts.
fn open_page(root: &IUIAutomationElement, page: &IUIAutomationCondition, bar: &str) -> Option<String> {
    let bare = |u: &str| {
        let rest = u.split_once("://").map(|x| x.1).unwrap_or(u);
        rest.trim_end_matches('/').trim_start_matches("www.").to_lowercase()
    };
    // A browser gets its pages ready for reading only once someone asks, so the first look may come too early.
    for _ in 0..5 {
        let mut open: Vec<String> = all_in(root, page, 8).iter().map(value).collect();
        open.retain(|u| linkwand_core::engine::web(u));
        if let Some(n) = open.iter().position(|u| bare(u) == bare(bar)).or((!open.is_empty()).then_some(0)) {
            return Some(open.swap_remove(n));
        }
        nap(120)
    }
    None
}

/// The first few of a kind, anywhere inside.
fn all_in(e: &IUIAutomationElement, what: &IUIAutomationCondition, most: i32) -> Vec<IUIAutomationElement> {
    let Ok(l) = (unsafe { e.FindAll(TreeScope_Descendants, what) }) else { return vec![] };
    let n = unsafe { l.Length() }.unwrap_or(0).min(most);
    (0..n).filter_map(|i| unsafe { l.GetElement(i) }.ok()).collect()
}

/// Built from Chrome, as a whole or only in the part under this place, like many of today's apps that look like Windows
/// apps.
pub(super) fn chromy(h: HWND, x: i32, y: i32) -> bool {
    shot::class(h).starts_with("Chrome_WidgetWin")
        || shot::class(unsafe { WindowFromPoint(POINT { x, y }) }).starts_with("Chrome_")
}

/// The page's own title, without the browser's name and, in Edge, without the profile and the count of other tabs.
pub(super) fn page_name(t: &str) -> String {
    if let Some(n) = [" \u{2014} Mozilla Firefox", " \u{2014} Mozilla Firefox Private Browsing"]
        .iter()
        .find_map(|e| t.strip_suffix(e))
    {
        return n.trim().to_string();
    }
    let mut n = t.rsplit_once(" - ").map(|x| x.0).unwrap_or(t);
    let extra = |p: &str| {
        matches!(p, "Personal" | "Work" | "InPrivate" | "School")
            || p.strip_prefix("Profile ").is_some_and(|d| d.parse::<u32>().is_ok())
    };
    if let Some((a, b)) = n.rsplit_once(" - ") {
        if extra(b) {
            n = a
        }
    }
    if let Some((a, b)) = n.rsplit_once(" and ") {
        if b.ends_with(" more page") || b.ends_with(" more pages") {
            n = a
        }
    }
    n.trim().to_string()
}

#[cfg(test)]
#[test]
fn names_of_pages() {
    for (t, n) in [
        ("Example Domain - Profile 1 - Microsoft\u{200b} Edge", "Example Domain"),
        ("A - B - Google Chrome", "A - B"),
        ("News and 3 more pages - Personal - Microsoft\u{200b} Edge", "News"),
        ("Mail", "Mail"),
        ("Links \u{2014} Mozilla Firefox", "Links"),
    ] {
        assert_eq!(page_name(t), n)
    }
}
