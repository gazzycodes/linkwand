//! Only in test builds: what the tests may ask of the running app.
use super::Ask;
use crate::win;
use serde_json::{json, Value};
use tao::event_loop::EventLoopProxy;

/// What tests may ask of the real thing.
pub fn answer(v: &Value, p: &EventLoopProxy<Ask>) -> Value {
    use windows::Win32::{Foundation::POINT, UI::WindowsAndMessaging::*};
    match v["t"].as_str().unwrap_or("") {
        "cursor" => {
            let mut c = POINT::default();
            unsafe {
                let _ = GetCursorPos(&mut c);
            }
            json!([c.x, c.y])
        }
        "monitors" => json!(win::shot::monitors().iter().map(|m| json!([m.x, m.y, m.w, m.h])).collect::<Vec<_>>()),
        "windows" => win::shot::list(),
        "place" => {
            unsafe {
                let _ = SetCursorPos(v["x"].as_i64().unwrap_or(0) as i32, v["y"].as_i64().unwrap_or(0) as i32);
            }
            Value::Null
        }
        "show" => {
            let _ = p.send_event(Ask::Show(""));
            Value::Null
        }
        "js" => {
            let _ = p.send_event(Ask::Js(v["js"].as_str().unwrap_or("").into()));
            Value::Null
        }
        "quit" => {
            let _ = p.send_event(Ask::Quit);
            Value::Null
        }
        "carry" => json!(win::carry::says()),
        "carry_sample" => {
            win::carry::sample(std::path::Path::new(v["to"].as_str().unwrap_or(".")));
            Value::Null
        }
        // What the page in the window makes of this, such as where something is.
        "read" => {
            let (back, said) = std::sync::mpsc::channel();
            let _ = p.send_event(Ask::Read(v["js"].as_str().unwrap_or("").into(), back));
            said.recv_timeout(std::time::Duration::from_secs(3))
                .ok()
                .and_then(|s| serde_json::from_str(&s).ok())
                .unwrap_or(Value::Null)
        }
        "menu" => {
            let _ = p.send_event(Ask::Menu);
            Value::Null
        }
        // Straight to Windows, without the app's own care, to see what Windows itself lets through: moves, buttons, the
        // wheel and keys, or placing the pointer.
        "raw" => {
            use linkwand_core::input::Input;
            let n = |i: usize| v["is"][i].as_i64().unwrap_or(0);
            let l = [match v["is"][0].as_str().unwrap_or("") {
                "move" => Input::Move(n(1) as i16 * 8, n(2) as i16 * 8),
                "button" => Input::Button(n(1) as u8, n(2) == 1),
                "wheel" => Input::Wheel(n(1) as i16, 0),
                "key" => Input::Key(n(1) as u16, n(2) == 1),
                _ => return Value::Null,
            }];
            if v["care"] == true {
                win::guard::send(&l)
            } else {
                win::keys::send(&l)
            }
            Value::Null
        }
        "regain" => win::guard::regain(v["how"].as_str().unwrap_or(""), v["title"].as_str().unwrap_or("")),
        "attempt" => win::guard::attempt(
            v["how"].as_str().unwrap_or(""),
            v["dx"].as_i64().unwrap_or(0) as i32,
            v["dy"].as_i64().unwrap_or(0) as i32,
        ),
        "sees" => {
            let h = unsafe { GetForegroundWindow() };
            let mut c = POINT::default();
            let u = unsafe {
                let _ = GetCursorPos(&mut c);
                GetAncestor(WindowFromPoint(c), GA_ROOT)
            };
            json!({
                "front": win::front::app(h).1,
                "front_above": win::front::above(h),
                "under": win::front::app(u).1,
                "under_above": win::front::above(u),
                "title": win::shot::title(h),
                "at": [c.x, c.y],
                "over": win::guard::sight().0,
                "refused": win::guard::REFUSED.load(std::sync::atomic::Ordering::Relaxed),
                "marked": win::guard::marked(),
                "left_down": unsafe { windows::Win32::UI::Input::KeyboardAndMouse::GetAsyncKeyState(1) } < 0
            })
        }
        "pops" => win::pops::listed(),
        "hand" => win::pops::hand(v["do"].as_str().unwrap_or(""), v["what"].as_str().unwrap_or("")),
        "closed" => json!(std::mem::take(&mut *win::pops::CLOSED.lock().unwrap())),
        "click" => win::pops::click(v["args"].as_str().unwrap_or(""), v["typed"].as_str().map(String::from)),
        "locked" => json!(win::pops::locked()),
        "clipboard" => json!(win::clip::describe()),
        "glow" => {
            win::glow::play(win::glow::Kind::Landed);
            Value::Null
        }
        "overhear" => {
            match win::sound::overhear(v["id"].as_str().unwrap_or(""), v["seconds"].as_f64().unwrap_or(2.0) as f32) {
                Ok(all) => {
                    let mut told = linkwand_cam::mic::measure(&all);
                    // The recording is a plain sound file: 48000 samples a second, one channel, after 44 bytes about
                    // it.
                    if let Some(file) = v["like"].as_str().and_then(|p| std::fs::read(p).ok()) {
                        let recording: Vec<f32> = file[44..]
                            .chunks_exact(2)
                            .map(|b| i16::from_le_bytes([b[0], b[1]]) as f32 / 32768.0)
                            .collect();
                        let l = linkwand_cam::mic::alike(&all, &recording);
                        told["alike"] = json!({
                            "least": l.least,
                            "half": l.half,
                            "worst": l.worst,
                            "bad": l.bad,
                            "pieces": l.pieces
                        })
                    }
                    told
                }
                Err(e) => json!({ "error": format!("{e:#}") }),
            }
        }
        "screen" => {
            let m = win::shot::monitors();
            match win::shot::screen(m[0]).and_then(|i| Ok(i.save(v["path"].as_str().unwrap_or("screen.png"))?)) {
                Ok(()) => json!(true),
                Err(e) => json!(e.to_string()),
            }
        }
        "tabs" => win::aim::tell(v),
        "find" => win::aim::find(v),
        "put" => win::aim::put(v),
        "shut" => win::shot::close_to_pictures(v),
        "measure" => win::aim::measure(v),
        "chain" => win::aim::chain(v),
        "markers" => match win::aim::aim(v["on"] == true) {
            Ok(v) => v,
            Err(e) => json!(e.to_string()),
        },
        _ => Value::Null,
    }
}
