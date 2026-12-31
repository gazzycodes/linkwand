//! How a second start of the program, or "Send to" in Explorer, reaches the copy that already runs. Only this Windows
//! user can write to it, and nobody from another PC.
use super::Ask;
use crate::win::setup;
use serde_json::Value;
use std::path::PathBuf;
use std::time::Duration;
use tao::event_loop::EventLoopProxy;
use tokio::{io::AsyncReadExt, net::windows::named_pipe::ServerOptions};

fn own() -> String {
    pipe_of("linkwand", &setup::data())
}

pub fn pipe_of(name: &str, d: &std::path::Path) -> String {
    let h = linkwand_core::id::sha256(d.to_string_lossy().to_lowercase().as_bytes());
    format!(r"\\.\pipe\{name}-{}", h[..8].iter().map(|b| format!("{b:02x}")).collect::<String>())
}

/// Hands a message to the copy that already runs. False when there is none.
pub fn tell_running(v: &Value) -> bool {
    tell(&own(), v)
}

pub fn tell(pipe: &str, v: &Value) -> bool {
    use std::io::Write;
    for _ in 0..10 {
        match std::fs::OpenOptions::new().write(true).open(pipe) {
            Ok(mut f) => return f.write_all(v.to_string().as_bytes()).is_ok(),
            Err(e) if e.raw_os_error() == Some(231) => std::thread::sleep(Duration::from_millis(60)),
            Err(_) => return false,
        }
    }
    false
}

/// Takes such messages for as long as the app runs.
pub async fn listen(p: EventLoopProxy<Ask>) {
    let me = own();
    let mut first = true;
    loop {
        let Ok(mut s) = ServerOptions::new()
            .first_pipe_instance(first)
            .access_outbound(false)
            .reject_remote_clients(true)
            .create(&me)
        else {
            tokio::time::sleep(Duration::from_secs(1)).await;
            continue;
        };
        first = false;
        if s.connect().await.is_err() {
            continue;
        }
        let mut b = Vec::new();
        let _ = tokio::time::timeout(Duration::from_secs(3), (&mut s).take(1 << 20).read_to_end(&mut b)).await;
        let v: Value = serde_json::from_slice(&b).unwrap_or(Value::Null);
        if v["quit"] == true {
            let _ = p.send_event(Ask::Quit);
        }
        if v["show"] == true {
            let _ = p.send_event(Ask::Show(""));
        }
        if let Some(l) = v["send"].as_array() {
            let _ = p.send_event(Ask::Send(l.iter().filter_map(|x| x.as_str()).map(PathBuf::from).collect()));
        }
    }
}
