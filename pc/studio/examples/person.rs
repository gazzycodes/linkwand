//! `person <picture> <mask.png>`: what the network finds in a picture, and how long it takes.
use linkwand_studio::net::Net;

fn main() -> anyhow::Result<()> {
    let args: Vec<String> = std::env::args().collect();
    let picture = image::open(&args[1])?.to_rgb8();
    let wide = picture.width() >= picture.height() * 5 / 4;
    let file: &[u8] = if wide { include_bytes!("../models/wide.net") } else { include_bytes!("../models/square.net") };
    let mut net = Net::load(file)?;
    let (w, h) = (net.width as u32, net.height as u32);
    let small = image::imageops::resize(&picture, w, h, image::imageops::FilterType::Triangle);
    for (to, from) in net.picture().iter_mut().zip(small.as_raw()) {
        *to = *from as f32 / 255.0
    }
    let began = std::time::Instant::now();
    for _ in 0..20 {
        net.run();
    }
    println!("{:.2} ms each", began.elapsed().as_secs_f64() * 50.0);
    let mask = net.run().iter().map(|v| (v * 255.0) as u8).collect();
    image::GrayImage::from_raw(w, h, mask).unwrap().save(&args[2])?;
    Ok(())
}
