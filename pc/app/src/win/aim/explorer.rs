//! File Explorer and the desktop: which folder is open, what is selected, which file is under the light.
use super::*;

pub(super) fn file(p: &Path) -> Value {
    json!({
        "kind": if p.is_dir() { "folder" } else { "file" },
        "path": p,
        "name": p.file_name().map(|n| n.to_string_lossy()),
        "size": std::fs::metadata(p).map(|m| m.len()).unwrap_or(0)
    })
}

/// One place Explorer shows: a window on Windows 10, a tab of a window on Windows 11, or the desktop.
pub(super) struct Tab {
    pub(super) own: HWND,
    pub(super) view: IFolderView2,
}

pub(super) fn text(p: windows::core::PWSTR) -> Option<String> {
    unsafe {
        let s = p.to_string().ok();
        CoTaskMemFree(Some(p.0 as _));
        s
    }
}

/// Drives and places without a file behind them are not something to hand over.
pub(super) fn real(i: &IShellItem) -> Option<PathBuf> {
    unsafe {
        i.GetDisplayName(SIGDN_FILESYSPATH)
            .ok()
            .and_then(text)
            .map(PathBuf::from)
            .filter(|p| p.file_name().is_some() && p.exists())
    }
}

impl Tab {
    fn of(d: &IDispatch) -> Option<Tab> {
        unsafe {
            let sb = d.cast::<IServiceProvider>().ok()?.QueryService::<IShellBrowser>(&SID_STopLevelBrowser).ok()?;
            let v = sb.QueryActiveShellView().ok()?;
            Some(Tab { own: sb.GetWindow().ok()?, view: v.cast().ok()? })
        }
    }

    /// Nothing for Home, This PC, a search and the like: those are not a folder on the disk.
    pub(super) fn folder(&self) -> Option<PathBuf> {
        unsafe {
            let id = self.view.GetFolder::<IPersistFolder2>().ok()?.GetCurFolder().ok()?;
            let mut b = [0u16; 1024];
            let ok = SHGetPathFromIDListEx(id, &mut b, GPFIDL_DEFAULT).as_bool();
            CoTaskMemFree(Some(id as _));
            ok.then(|| PathBuf::from(String::from_utf16_lossy(&b[..b.iter().position(|c| *c == 0).unwrap_or(0)])))
                .filter(|p| p.is_dir())
        }
    }

    pub(super) fn selected(&self) -> Vec<PathBuf> {
        unsafe {
            let Ok(l) = self.view.Items::<IShellItemArray>(SVGIO_SELECTION) else { return vec![] };
            (0..l.GetCount().unwrap_or(0).min(200)).filter_map(|k| real(&l.GetItemAt(k).ok()?)).collect()
        }
    }

    /// The file behind an icon or row. Asks Explorer itself, since `Report` can be Report.pdf or Report.docx, and a
    /// search shows files from many folders.
    pub(super) fn file(&self, hit: &Hit) -> Option<PathBuf> {
        unsafe {
            let at = |i: i32| self.view.GetItem::<IShellItem>(i).ok();
            let called = |i: &IShellItem| {
                i.GetDisplayName(SIGDN_NORMALDISPLAY).ok().and_then(text).is_some_and(|n| n == hit.name)
            };
            if let Some(i) = hit.id.parse().ok().and_then(at).filter(called) {
                return real(&i);
            }
            let n = self.view.ItemCount(SVGIO_ALLVIEW).unwrap_or(0);
            if n <= 3000 {
                let v: Vec<_> = (0..n).filter_map(at).filter(called).take(2).collect();
                if v.len() == 1 {
                    return real(&v[0]);
                }
                if v.len() > 1 {
                    return None;
                }
            }
            named(&[self.folder()?], &hit.name)
        }
    }
}

/// Everything Explorer shows inside this window. Windows 11 lists each tab as if it were a window of its own.
pub(super) fn tabs(h: HWND) -> Vec<Tab> {
    unsafe {
        let Ok(ws) = CoCreateInstance::<_, IShellWindows>(&ShellWindows, None, CLSCTX_ALL) else { return vec![] };
        (0..ws.Count().unwrap_or(0))
            .filter_map(|i| Tab::of(&ws.Item(&VARIANT::from(i)).ok()?))
            .filter(|t| GetAncestor(t.own, GA_ROOT) == h)
            .collect()
    }
}

/// The windows that hold the tabs, the one in front first. None on Windows 10.
pub(super) fn holders(h: HWND) -> Vec<HWND> {
    let mut v = vec![];
    let mut last = None;
    while let Ok(w) = unsafe { FindWindowExW(Some(h), last, w!("ShellTabWindowClass"), None) } {
        if w.is_invalid() || v.len() > 500 {
            break;
        }
        v.push(w);
        last = Some(w)
    }
    v
}

/// The tab a person sees. When that can't be told there is no answer: another tab's folder would be a wrong one.
pub(super) fn open_tab(h: HWND) -> Option<Tab> {
    let front = holders(h).into_iter().next();
    let mut t: Vec<Tab> = tabs(h).into_iter().filter(|t| front.is_none_or(|f| f == t.own)).collect();
    if t.len() == 1 {
        t.pop()
    } else {
        None
    }
}

pub(super) fn desktop_view() -> Option<Tab> {
    unsafe {
        let ws: IShellWindows = CoCreateInstance(&ShellWindows, None, CLSCTX_ALL).ok()?;
        let mut h = 0;
        let v = VARIANT::default();
        Tab::of(&ws.FindWindowSW(&v, &v, SWC_DESKTOP, &mut h, SWFO_NEEDDISPATCH).ok()?)
    }
}

/// An icon or row: the words under it, and the number Explorer gives it.
pub(super) struct Hit {
    pub(super) name: String,
    pub(super) id: String,
}

/// The icon or row at a place. The tree on the left doesn't count: its names have nothing to do with the open folder.
pub(super) fn item_at(x: i32, y: i32) -> Option<Hit> {
    unsafe {
        let a = uia().ok()?;
        let mut e = a.ElementFromPoint(POINT { x, y }).ok()?;
        let w = a.ControlViewWalker().ok()?;
        for _ in 0..6 {
            let t = e.CurrentControlType().ok()?;
            if t == UIA_ListItemControlTypeId || t == UIA_DataItemControlTypeId {
                return Some(Hit {
                    name: e.CurrentName().ok()?.to_string(),
                    id: e.CurrentAutomationId().map(|i| i.to_string()).unwrap_or_default(),
                })
                .filter(|h| !h.name.is_empty());
            }
            e = w.GetParentElement(&e).ok()?
        }
        None
    }
}

/// Explorer may hide endings, so `Report` can mean `Report.pdf`, but only when no other file could be meant.
pub(super) fn named(dirs: &[PathBuf], n: &str) -> Option<PathBuf> {
    let l = n.to_lowercase();
    let v: Vec<PathBuf> = dirs
        .iter()
        .flat_map(|d| std::fs::read_dir(d).into_iter().flatten().flatten())
        .map(|e| e.path())
        .filter(|p| {
            p.file_name().is_some_and(|s| s.to_string_lossy().to_lowercase() == l)
                || p.file_stem().is_some_and(|s| s.to_string_lossy().to_lowercase() == l)
        })
        .take(2)
        .collect();
    if v.len() == 1 {
        v.into_iter().next()
    } else {
        None
    }
}
