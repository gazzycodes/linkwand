//! `cargo run -p linkwand-core --features lab --example fake_pc -- <folder> <port>`: the PC side without Windows.
fn page(p: &str) -> Option<(Vec<u8>, &'static str)> {
    let p = if p == "/" { "/index.html" } else { p };
    if p.contains("..") {
        return None;
    }
    let b =
        std::fs::read(std::path::Path::new(concat!(env!("CARGO_MANIFEST_DIR"), "/../app/ui")).join(&p[1..])).ok()?;
    Some((
        b,
        match p.rsplit('.').next() {
            Some("html") => "text/html; charset=utf-8",
            Some("js") => "text/javascript",
            Some("css") => "text/css",
            Some("svg") => "image/svg+xml",
            Some("woff2") => "font/woff2",
            _ => "application/octet-stream",
        },
    ))
}

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    let a: Vec<String> = std::env::args().collect();
    linkwand_core::lab::fake(std::path::Path::new(&a[1]), a[2].parse()?, page, |_| None).await
}
