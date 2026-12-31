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

/// For now: which way of listing a crowded part of a page costs what.
pub fn measure(v: &Value) -> Value {
    let p = POINT { x: v["x"].as_i64().unwrap_or(0) as i32, y: v["y"].as_i64().unwrap_or(0) as i32 };
    com(move || unsafe {
        let a = uia()?;
        let walk = a.ControlViewWalker()?;
        let any = a.ControlViewCondition()?;
        let mut e = a.ElementFromPoint(p)?;
        // The part with the most pieces on the way up.
        let mut best = (0, e.clone());
        for _ in 0..12 {
            let n = e.FindAll(TreeScope_Children, &any)?.Length()?;
            if n > best.0 {
                best = (n, e.clone())
            }
            if e.CurrentControlType()? == UIA_DocumentControlTypeId {
                break;
            }
            e = walk.GetParentElement(&e)?;
        }
        let (n, big) = best;
        let few = [UIA_ControlTypePropertyId, UIA_BoundingRectanglePropertyId];
        let rect = [UIA_BoundingRectanglePropertyId];
        let ids = [UIA_ControlTypePropertyId, UIA_BoundingRectanglePropertyId, UIA_RuntimeIdPropertyId];
        let all = [
            UIA_ControlTypePropertyId,
            UIA_BoundingRectanglePropertyId,
            UIA_NamePropertyId,
            UIA_ValueValuePropertyId,
            UIA_NativeWindowHandlePropertyId,
        ];
        let mut out = vec![json!(["pieces", n])];
        let ask = |props: &[UIA_PROPERTY_ID], live: bool| -> Result<IUIAutomationCacheRequest> {
            let c = a.CreateCacheRequest()?;
            for q in props {
                c.AddProperty(*q)?
            }
            if !live {
                c.SetAutomationElementMode(AutomationElementMode_None)?
            }
            Ok(c)
        };
        let every = a.CreateTrueCondition()?;
        for round in 0..3 {
            for (name, props, live, cond) in [
                ("all, live", &all[..], true, &any),
                ("all, dead", &all[..], false, &any),
                ("few, live", &few[..], true, &any),
                ("few, dead", &few[..], false, &any),
                ("rect, dead", &rect[..], false, &any),
                ("rect, dead, raw", &rect[..], false, &every),
                ("ids, dead", &ids[..], false, &any),
            ] {
                let c = ask(props, live)?;
                let t = std::time::Instant::now();
                let l = big.FindAllBuildCache(TreeScope_Children, cond, &c)?;
                let (m, t1) = (l.Length()?, t.elapsed());
                for i in 0..m {
                    let _ = l.GetElement(i)?.CachedBoundingRectangle();
                }
                drop(l);
                out.push(json!([round, name, m, t1.as_millis() as u64, t.elapsed().as_millis() as u64]))
            }
            // The near ones once more, by their numbers or by their places.
            let l = big.FindAllBuildCache(TreeScope_Children, &any, &ask(&ids, false)?)?;
            let near: Vec<_> = (0..l.Length()?)
                .filter_map(|i| l.GetElement(i).ok())
                .filter(|e| {
                    e.CachedBoundingRectangle().is_ok_and(|b| {
                        b.right > b.left
                            && (b.left - p.x).max(p.x - b.right).max(0) < 110
                            && (b.top - p.y).max(p.y - b.bottom).max(0) < 110
                    })
                })
                .collect();
            for (name, what) in [("by id", UIA_RuntimeIdPropertyId), ("by place", UIA_BoundingRectanglePropertyId)] {
                let t = std::time::Instant::now();
                let r = (|| -> Result<i32> {
                    let mut c: Option<IUIAutomationCondition> = None;
                    for e in &near {
                        let one: IUIAutomationCondition =
                            a.CreatePropertyCondition(what, &e.GetCachedPropertyValue(what)?)?.cast()?;
                        c = Some(match c {
                            None => one,
                            Some(o) => a.CreateOrCondition(&o, &one)?.cast()?,
                        })
                    }
                    Ok(big
                        .FindAllBuildCache(TreeScope_Children, &c.context("none near")?, &ask(&all, true)?)?
                        .Length()?)
                })();
                out.push(json!([round, name, near.len(), t.elapsed().as_millis() as u64, format!("{r:?}")]))
            }
            let t = std::time::Instant::now();
            let mut k = 0;
            if let Ok(mut e) = walk.GetFirstChildElementBuildCache(&big, &ask(&all, true)?) {
                k = 1;
                while k < 40 {
                    let Ok(m) = walk.GetNextSiblingElementBuildCache(&e, &ask(&all, true)?) else { break };
                    e = m;
                    k += 1
                }
            }
            out.push(json!([round, "next to next", k, t.elapsed().as_millis() as u64]))
        }
        Ok(json!(out))
    })
    .unwrap_or_else(|e| json!(e.to_string()))
}
