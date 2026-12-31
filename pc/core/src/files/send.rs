//! The sending side of a transfer.
use super::*;

pub async fn send<S: AsyncRead + AsyncWrite + Unpin>(s: &mut S, load: &Load, p: &Progress) -> Result<()> {
    let items = &load.items;
    let mut gone: Vec<String> = vec![];
    p.total.store(items.iter().map(|i| i.size).sum(), Relaxed);
    p.done.store(0, Relaxed);
    p.files.store(0, Relaxed);
    frame::write(
        s,
        &Frame::msg(json!({
            "t": "batch",
            "n": items.len(),
            "size": p.total.load(Relaxed),
            "dirs": load.empty,
            "left": load.note()
        })),
    )
    .await?;
    // An app from before this says nothing about files that vanish on the way, so there the batch stops, as it always
    // did.
    let head = reply(s).await?;
    let knows = head["gone"] == true;
    let said = |more: &[String]| {
        let mut l = load.left.clone();
        l.extend_from_slice(more);
        [head["note"].as_str().unwrap_or("").chars().take(400).collect::<String>(), left(&l)]
            .into_iter()
            .filter(|t| !t.is_empty())
            .collect::<Vec<_>>()
            .join(". ")
    };
    *p.note.lock().unwrap() = said(&[]);
    for i in items {
        p.go()?;
        *p.file.lock().unwrap() = i.name.clone();
        let mut f = match std::fs::File::open(&i.path) {
            Ok(f) => f,
            Err(_) if knows && items.len() > 1 => {
                frame::write(s, &Frame::msg(json!({"t": "file", "gone": true, "name": i.name, "size": i.size})))
                    .await?;
                reply(s).await?;
                gone.push(i.name.clone());
                *p.note.lock().unwrap() = said(&gone);
                p.done.fetch_add(i.size, Relaxed);
                continue;
            }
            Err(e) => return Err(e).with_context(|| format!("can't open {}", i.name)),
        };
        frame::write(s, &Frame::msg(json!({"t": "file", "name": i.name, "size": i.size, "mtime": i.mtime}))).await?;
        let r = reply(s).await?;
        if r["skip"] == true {
            p.done.fetch_add(i.size, Relaxed);
            p.files.fetch_add(1, Relaxed);
            continue;
        }
        let have = r["have"].as_u64().unwrap_or(0).min(i.size);
        // The digest covers the whole file, also the part the other side kept from an earlier try.
        let mut d = digest::Context::new(&digest::SHA256);
        let mut buf = vec![0u8; CHUNK];
        let mut at = 0u64;
        while at < i.size {
            p.go()?;
            let want = CHUNK.min((if at < have { have } else { i.size } - at) as usize);
            let n = f.read(&mut buf[..want])?;
            if n == 0 {
                bail!("{} got shorter while it was being sent", i.name)
            }
            d.update(&buf[..n]);
            at += n as u64;
            if at > have {
                frame::write(s, &Frame::Chunk(buf[..n].to_vec())).await?
            }
            p.done.fetch_add(n as u64, Relaxed);
        }
        frame::write(s, &Frame::msg(json!({"t": "end", "sha": b64(d.finish().as_ref())}))).await?;
        reply(s).await?;
        p.files.fetch_add(1, Relaxed);
    }
    Ok(())
}

pub(super) async fn reply<S: AsyncRead + Unpin>(s: &mut S) -> Result<Value> {
    let v = message(s).await?;
    if let Some(e) = v["err"].as_str() {
        bail!("{e}")
    }
    Ok(v)
}
