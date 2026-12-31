//! Which document a program has open, from its title, what it was started with and what was used last.
use super::*;

/// Office and others tell Windows which documents they have open.
pub(super) fn running() -> Vec<PathBuf> {
    unsafe {
        let (Ok(t), Ok(c)) = (GetRunningObjectTable(0), CreateBindCtx(0)) else { return vec![] };
        let Ok(all) = t.EnumRunning() else { return vec![] };
        let mut v = vec![];
        for _ in 0..500 {
            let mut m = [None];
            let mut n = 0;
            if all.Next(&mut m, Some(&mut n)).is_err() || n == 0 {
                break;
            }
            if let Some(p) = m[0].take().and_then(|m| m.GetDisplayName(&c, None).ok()).and_then(text).map(PathBuf::from)
            {
                if p.is_absolute() && p.is_file() {
                    v.push(p)
                }
            }
        }
        v
    }
}

/// Many apps are started with the file they show.
pub(super) fn started_with(h: HWND) -> Vec<PathBuf> {
    let line = (|| unsafe {
        let mut pid = 0;
        GetWindowThreadProcessId(h, Some(&mut pid));
        let p = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid).ok()?;
        #[link(name = "ntdll")]
        extern "system" {
            fn NtQueryInformationProcess(p: HANDLE, class: u32, out: *mut u8, n: u32, got: *mut u32) -> i32;
        }
        let mut b = vec![0u8; 66000];
        let mut n = 0;
        let r = NtQueryInformationProcess(p, 60, b.as_mut_ptr(), b.len() as u32, &mut n);
        let _ = CloseHandle(p);
        if r < 0 {
            return None;
        }
        // A counted string: its length in bytes, then a pointer into this same buffer.
        let l = u16::from_le_bytes([b[0], b[1]]) as usize;
        let s: Vec<u16> = b[16..16 + l].chunks_exact(2).map(|c| u16::from_le_bytes([c[0], c[1]])).collect();
        Some(s)
    })();
    let Some(mut l) = line else { return vec![] };
    l.push(0);
    let mut n = 0;
    unsafe {
        let a = CommandLineToArgvW(windows::core::PCWSTR(l.as_ptr()), &mut n);
        if a.is_null() {
            return vec![];
        }
        let v = (1..n as usize)
            .filter_map(|i| (*a.add(i)).to_string().ok())
            .map(PathBuf::from)
            .filter(|p| p.is_absolute() && p.is_file())
            .collect();
        LocalFree(Some(HLOCAL(a as _)));
        v
    }
}

/// Windows keeps a shortcut to every file opened lately: the file, and whether that was since `start`.
pub(super) fn recent(title: &str, start: Option<SystemTime>) -> Vec<(PathBuf, bool)> {
    let Some(dir) = shell::known("recent") else { return vec![] };
    let mut all: Vec<_> = std::fs::read_dir(dir)
        .into_iter()
        .flatten()
        .flatten()
        .filter_map(|e| {
            let n = e.file_name().to_string_lossy().to_string();
            Some((e.metadata().ok()?.modified().ok()?, PathBuf::from(plain(n.strip_suffix(".lnk")?)), e.path()))
        })
        .collect();
    all.sort_by(|a, b| b.0.cmp(&a.0));
    all.into_iter()
        .take(150)
        .filter(|(_, n, _)| tells(title, n) > 0)
        .filter_map(|(t, _, p)| {
            shell::target(&p)
                .filter(|p| p.is_file())
                .map(|p| (p, start.is_some_and(|s| t + Duration::from_secs(10) >= s)))
        })
        .collect()
}

/// A second file of the same name gets a shortcut called "name (2)".
pub(super) fn plain(n: &str) -> &str {
    n.strip_suffix(')')
        .and_then(|r| r.rsplit_once(" ("))
        .filter(|(a, k)| !a.is_empty() && !k.is_empty() && k.bytes().all(|c| c.is_ascii_digit()))
        .map(|x| x.0)
        .unwrap_or(n)
}

/// How sure a window's title is about a file: nothing, or more the more of it stands there. "Catalog.txt" says nothing
/// about log.txt.
pub(super) fn tells(title: &str, file: &Path) -> usize {
    let tidy = |s: &str| {
        s.chars()
            .filter(|c| !matches!(c, '\u{200b}' | '\u{200e}' | '\u{200f}'))
            .collect::<String>()
            .to_lowercase()
            .split_whitespace()
            .collect::<Vec<_>>()
            .join(" ")
    };
    let t = tidy(title);
    let t = t.trim_start_matches(['*', '●', '•', ' ']);
    let Some(name) = file.file_name().map(|n| tidy(&n.to_string_lossy())).filter(|n| !n.is_empty()) else { return 0 };
    let whole = tidy(&file.to_string_lossy());
    if file.is_absolute() && t.contains(&whole) {
        return 1000 + whole.len();
    }
    let ends = |r: &str| {
        r.is_empty()
            || [" - ", " – ", " — ", " | ", " (", " [", " @", " •", " ●", " *", "*", "\"", "”", "]", ")", ","]
                .iter()
                .any(|e| r.starts_with(e))
    };
    if file.extension().is_some()
        && t.match_indices(&name).any(|(i, _)| {
            (i == 0
                || [" - ", " – ", " — ", " | ", "\\", "/", "[", "(", "\"", "“", ": "]
                    .iter()
                    .any(|b| t[..i].ends_with(b)))
                && ends(&t[i + name.len()..])
        })
    {
        return 500 + name.len();
    }
    // Endings can be hidden. Then only the very start of the title counts, with no more than the app's name behind it.
    let stem = file.file_stem().map(|n| tidy(&n.to_string_lossy())).unwrap_or_default();
    let Some(r) = t.strip_prefix(&stem).filter(|r| !stem.is_empty() && ends(r)) else { return 0 };
    let more = r.replace(['–', '—'], "-");
    if more
        .split(" - ")
        .map(str::trim)
        .filter(|p| !matches!(*p, "" | "saved" | "read-only" | "compatibility mode" | "protected view"))
        .count()
        <= 1
    {
        stem.len()
    } else {
        0
    }
}

#[cfg(test)]
#[test]
fn titles_and_files() {
    let best = |t: &str, l: &[&str]| {
        let mut v: Vec<_> = l.iter().map(|f| (tells(t, Path::new(f)), *f)).filter(|x| x.0 > 0).collect();
        v.sort();
        v.last().map(|x| x.1.to_string())
    };
    for (t, l, want) in [
        ("*Plan.txt - Notepad", &["Plan.txt", "Other.txt"][..], Some("Plan.txt")),
        ("Catalog.txt - Notepad", &["log.txt"], None),
        ("My log.txt - Notepad", &["log.txt"], None),
        ("Report - Word", &["Report.docx"], Some("Report.docx")),
        ("Report.docx - Word", &["Report.pdf"], None),
        ("Report - Q3.docx - Word", &["Report.docx", "Report - Q3.docx"], Some("Report - Q3.docx")),
        ("Report - Q3 - Word", &["Report.docx"], None),
        ("Letter.docx - Word", &["Word.docx"], None),
        ("Report.docx  -  Compatibility Mode - Word", &["Report.docx"], Some("Report.docx")),
        ("Report  -  Compatibility Mode - Word", &["Report.docx"], Some("Report.docx")),
        ("main.rs - project - Visual Studio Code", &["main.rs"], Some("main.rs")),
        ("\u{200e}clip.mp4 - Player", &["clip.mp4"], Some("clip.mp4")),
        ("face.psd @ 100% (RGB/8)", &["face.psd"], Some("face.psd")),
        ("Untitled - Notepad", &["Notes.txt"], None),
        ("Inbox - Mail", &["box.txt"], None),
    ] {
        assert_eq!(best(t, l).as_deref(), want, "{t}")
    }
    assert_eq!((plain("a.txt (2)"), plain("a (b)"), plain("(2)")), ("a.txt", "a (b)", "(2)"));
}

/// Many editors write the whole path into the title, with their own signs around it.
pub(super) fn in_title(title: &str) -> Option<PathBuf> {
    let c: Vec<(usize, char)> = title.char_indices().collect();
    for (k, &(i, x)) in c.iter().enumerate() {
        let drive = x.is_ascii_alphabetic()
            && c.get(k + 1).is_some_and(|y| y.1 == ':')
            && c.get(k + 2).is_some_and(|y| matches!(y.1, '\\' | '/'))
            && (k == 0 || !c[k - 1].1.is_alphanumeric());
        // Drives only. Merely looking at a \\\\server path from a title could sign this PC in there.
        if !drive {
            continue;
        }
        // The longest piece that really is a file. Names may hold spaces, dashes and brackets, so every end is tried.
        for &(j, y) in c[k..].iter().rev() {
            let p = Path::new(title[i..j + y.len_utf8()].trim_end());
            if p.is_file() {
                return Some(p.to_path_buf());
            }
        }
    }
    None
}

#[cfg(test)]
#[test]
fn paths_in_titles() {
    let d = std::env::temp_dir().join("linkwand titles");
    std::fs::create_dir_all(&d).unwrap();
    let f = d.join("My notes - old (2).txt");
    std::fs::write(&f, "x").unwrap();
    let s = f.to_string_lossy().to_string();
    for t in [
        format!("{s} - Editor"),
        format!("{s} • (project) - Editor"),
        format!("*{s} - Editor"),
        format!("{s}* - Editor"),
        s.clone(),
    ] {
        assert_eq!(in_title(&t), Some(f.clone()), "{t}")
    }
    for t in
        ["Untitled - Editor", "C: - Editor", "http://example.com/a.txt - Browser", "C:\\no such\\file.txt - Editor"]
    {
        assert_eq!(in_title(t), None, "{t}")
    }
    let _ = std::fs::remove_dir_all(d);
}

/// The document a window shows. The title belongs to the open tab; files of the same name that can't be told apart give
/// no answer.
pub(super) fn document(h: HWND, title: &str) -> Option<PathBuf> {
    if let Some(p) = in_title(title) {
        return Some(p);
    }
    let start = began(h);
    let mut all: Vec<(PathBuf, bool)> = running().into_iter().chain(started_with(h)).map(|p| (p, true)).collect();
    all.extend(recent(title, start));
    let sure = |p: &Path| tells(title, p);
    let top = all.iter().map(|x| sure(&x.0)).max().filter(|n| *n > 0)?;
    let mut v: Vec<(PathBuf, bool)> = vec![];
    for (p, now) in all.into_iter().filter(|x| sure(&x.0) == top) {
        match v.iter_mut().find(|x| same(&x.0, &p)) {
            Some(x) => x.1 |= now,
            None => v.push((p, now)),
        }
    }
    if v.len() > 1 {
        v.retain(|x| x.1)
    }
    if v.len() == 1 {
        v.pop().map(|x| x.0)
    } else {
        None
    }
}

/// The same file can be written in two ways, for example with a short name like RUNNER~1.
pub(super) fn same(a: &Path, b: &Path) -> bool {
    a == b || matches!((std::fs::canonicalize(a), std::fs::canonicalize(b)), (Ok(x), Ok(y)) if x == y)
}

/// When the app of this window was started.
pub(super) fn began(h: HWND) -> Option<SystemTime> {
    unsafe {
        let mut pid = 0;
        GetWindowThreadProcessId(h, Some(&mut pid));
        let p = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid).ok()?;
        let mut t = [FILETIME::default(); 4];
        let [a, b, c, d] = &mut t;
        let r = GetProcessTimes(p, a, b, c, d);
        let _ = CloseHandle(p);
        r.ok()?;
        let n = (t[0].dwHighDateTime as u64) << 32 | t[0].dwLowDateTime as u64;
        Some(SystemTime::UNIX_EPOCH + Duration::from_nanos(n.checked_sub(116_444_736_000_000_000)? * 100))
    }
}

#[cfg(test)]
#[test]
fn documents_that_are_open() {
    let p = std::env::temp_dir().join("linkwand open document.txt");
    std::fs::write(&p, "x").unwrap();
    let q = p.clone();
    com(move || unsafe {
        let m = CreateFileMoniker(&windows::core::HSTRING::from(q.as_os_str()))?;
        let t = GetRunningObjectTable(0)?;
        let k = t.Register(ROTFLAGS_REGISTRATIONKEEPSALIVE, &m.cast::<windows::core::IUnknown>()?, &m)?;
        let l = running();
        t.Revoke(k)?;
        assert!(l.iter().any(|x| same(x, &q)), "{l:?}");
        Ok(())
    })
    .unwrap();
    let _ = std::fs::remove_file(p);
}
