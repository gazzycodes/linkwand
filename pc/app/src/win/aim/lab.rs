//! Only in test builds: what the tests ask for, to check what Point to grab sees.
use super::*;

/// For tests: every sign that could tell the open tab apart.
pub fn tell(v: &Value) -> Value {
    com(move || {
        Ok(Value::Array(
            shot::windows()
                .into_iter()
                .filter(|h| front::app(*h).0 == "explorer")
                .map(|h| unsafe {
                    let l: Vec<Value> = tabs(h)
                        .iter()
                        .map(|t| {
                            json!({
                                "own": t.own.0 as isize,
                                "class": shot::class(t.own),
                                "own_seen": IsWindowVisible(t.own).as_bool(),
                                "view_seen": t
                                    .view
                                    .cast::<IShellView>()
                                    .and_then(|w| w.GetWindow())
                                    .map(|w| IsWindowVisible(w).as_bool())
                                    .unwrap_or(false),
                                "folder": t.folder(),
                                "selected": t.selected().len(),
                                "count": t.view.ItemCount(SVGIO_ALLVIEW).ok()
                            })
                        })
                        .collect();
                    let (mut all, n): (Vec<Value>, _) = (
                        vec![],
                        CoCreateInstance::<_, IShellWindows>(&ShellWindows, None, CLSCTX_ALL)
                            .and_then(|w| Ok((w.Count()?, w))),
                    );
                    if let Ok((n, w)) = n {
                        for i in 0..n {
                            if let Ok(d) = w.Item(&VARIANT::from(i)) {
                                all.push(json!(d.cast::<IWebBrowserApp>().and_then(|b| b.HWND()).map(|x| x.0).ok()))
                            }
                        }
                    }
                    json!({
                        "id": h.0 as isize,
                        "title": shot::title(h),
                        "holders": holders(h)
                            .iter()
                            .map(|w| json!([w.0 as isize, IsWindowVisible(*w).as_bool()]))
                            .collect::<Vec<_>>(),
                        "tabs": l,
                        "listed": all,
                        "open": open_tab(h).map(|t| t.folder())
                    })
                })
                .chain([v["x"]
                    .as_i64()
                    .zip(v["y"].as_i64())
                    .and_then(|(x, y)| item_at(x as i32, y as i32))
                    .map(|i| json!({"name": i.name, "id": i.id}))
                    .unwrap_or(Value::Null)])
                .collect(),
        ))
    })
    .unwrap_or(Value::Null)
}

/// For tests: where something with this name is inside a window.
pub fn find(v: &Value) -> Value {
    com(move || unsafe {
        let a = uia()?;
        let c = a.CreatePropertyConditionEx(
            UIA_NamePropertyId,
            &VARIANT::from(v["name"].as_str().unwrap_or("")),
            if v["part"] == true {
                PropertyConditionFlags(PropertyConditionFlags_IgnoreCase.0 | PropertyConditionFlags_MatchSubstring.0)
            } else {
                PropertyConditionFlags_IgnoreCase
            },
        )?;
        let l = a
            .ElementFromHandle(
                Some(HWND(v["id"].as_i64().unwrap_or(0) as _))
                    .filter(|h| !h.is_invalid())
                    .unwrap_or(GetDesktopWindow()),
            )?
            .FindAll(TreeScope_Descendants, &c)?;
        Ok(Value::Array(
            (0..l.Length()?.min(20))
                .filter_map(|i| {
                    let e = l.GetElement(i).ok()?;
                    let r = e.CurrentBoundingRectangle().ok()?;
                    Some(json!({
                        "name": e.CurrentName().unwrap_or_default().to_string(),
                        "kind": e.CurrentControlType().ok()?.0,
                        "x": r.left,
                        "y": r.top,
                        "w": r.right - r.left,
                        "h": r.bottom - r.top,
                        "auto": e.CurrentAutomationId().ok()?.to_string()
                    }))
                })
                .collect(),
        ))
    })
    .unwrap_or_else(|e| json!(e.to_string()))
}

/// For tests: puts a window somewhere, in front of the others.
pub fn put(v: &Value) -> Value {
    let n = |k: &str| v[k].as_i64().unwrap_or(0) as i32;
    unsafe {
        let h = HWND(v["id"].as_i64().unwrap_or(0) as _);
        let _ = ShowWindow(h, SW_RESTORE);
        let r = SetWindowPos(h, Some(HWND_TOP), n("x"), n("y"), n("w"), n("h"), SWP_SHOWWINDOW);
        json!([r.is_ok(), SetForegroundWindow(h).as_bool()])
    }
}

/// For tests: what lies at a point, from the smallest thing to the window.
pub fn chain(v: &Value) -> Value {
    let p = POINT { x: v["x"].as_i64().unwrap_or(0) as i32, y: v["y"].as_i64().unwrap_or(0) as i32 };
    com(move || unsafe {
        let a = uia()?;
        let up = a.ControlViewWalker()?;
        let mut e = a.ElementFromPoint(p).ok();
        let mut o = vec![];
        while let Some(x) = e {
            if o.len() > 20 {
                break;
            }
            o.push(format!(
                "{} {} {:?} {}",
                x.CurrentControlType().map(|t| t.0).unwrap_or(0),
                x.CurrentClassName().map(|t| t.to_string()).unwrap_or_default(),
                x.CurrentName().map(|t| t.to_string().chars().take(30).collect::<String>()).unwrap_or_default(),
                if x.GetCurrentPatternAs::<IUIAutomationTextPattern>(UIA_TextPatternId).is_ok() { "text" } else { "" }
            ));
            e = up.GetParentElement(&x).ok()
        }
        Ok(json!(o))
    })
    .unwrap_or(Value::Null)
}

/// For now: links around a place that would be missed by whoever only asks for what isn't off the screen.
pub fn hidden(v: &Value) -> Value {
    let (x, y) = (v["x"].as_i64().unwrap_or(0) as i32, v["y"].as_i64().unwrap_or(0) as i32);
    com(move || unsafe {
        let a = uia()?;
        let walk = a.ControlViewWalker()?;
        let page = a.CreateTreeWalker(&is(&a, UIA_DocumentControlTypeId)?)?;
        let doc = page.NormalizeElement(&a.ElementFromPoint(POINT { x, y })?)?;
        let l = doc.FindAll(TreeScope_Descendants, &is(&a, UIA_HyperlinkControlTypeId)?)?;
        let (mut n, mut lost) = (0, vec![]);
        for i in 0..l.Length()? {
            let e = l.GetElement(i)?;
            let r = rect(&e);
            let dx = (r.left - x).max(x - r.right).max(0) as f64;
            let dy = (r.top - y).max(y - r.bottom).max(0) as f64;
            if r.right <= r.left || r.bottom <= r.top || dx.hypot(dy) > 110.0 {
                continue;
            }
            n += 1;
            let mut p = e.clone();
            for up in 0..30 {
                let k = p.CurrentControlType()?;
                if k == UIA_DocumentControlTypeId {
                    break;
                }
                if p.CurrentIsOffscreen()?.as_bool() {
                    let b = rect(&p);
                    lost.push(json!([title(&e), up, k.0, b.left, b.top, b.right, b.bottom]));
                    break;
                }
                p = walk.GetParentElement(&p)?
            }
        }
        Ok(json!({"near": n, "lost": lost}))
    })
    .unwrap_or_else(|e| json!(e.to_string()))
}
