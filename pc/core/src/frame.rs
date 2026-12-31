//! What travels inside the encrypted link: small frames, one after another.
//! `length (4 bytes, big endian) | kind (1 byte) | body`.
use anyhow::{bail, Result};
use serde_json::Value;
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt};

/// Nothing legitimate is larger. A bigger length means a broken or hostile peer.
pub const MAX: usize = 24 << 20;
pub const CHUNK: usize = 256 << 10;

#[derive(Debug, Clone, PartialEq)]
pub enum Frame {
    /// A message, with optional raw bytes (a picture, for example) beside it.
    Msg(Value, Vec<u8>),
    /// Mouse and keyboard events, kept tiny because there are many.
    Input(Vec<u8>),
    /// A piece of a file.
    Chunk(Vec<u8>),
}

impl Frame {
    pub fn msg(v: Value) -> Frame {
        Frame::Msg(v, Vec::new())
    }

    pub fn encode(&self) -> Vec<u8> {
        let (kind, a, b): (u8, Vec<u8>, &[u8]) = match self {
            Frame::Msg(v, blob) => {
                let j = serde_json::to_vec(v).expect("json");
                let mut h = Vec::with_capacity(4 + j.len());
                h.extend_from_slice(&(j.len() as u32).to_be_bytes());
                h.extend_from_slice(&j);
                (0, h, blob)
            }
            Frame::Input(b) => (1, Vec::new(), b),
            Frame::Chunk(b) => (2, Vec::new(), b),
        };
        let mut out = Vec::with_capacity(5 + a.len() + b.len());
        out.extend_from_slice(&((1 + a.len() + b.len()) as u32).to_be_bytes());
        out.push(kind);
        out.extend_from_slice(&a);
        out.extend_from_slice(b);
        out
    }

    pub fn decode(mut body: Vec<u8>) -> Result<Frame> {
        if body.is_empty() {
            bail!("empty frame")
        }
        match body[0] {
            0 => {
                if body.len() < 5 {
                    bail!("short message")
                }
                let n = u32::from_be_bytes(body[1..5].try_into()?) as usize;
                if n > body.len() - 5 {
                    bail!("message longer than its frame")
                }
                let v = serde_json::from_slice(&body[5..5 + n])?;
                Ok(Frame::Msg(v, body.split_off(5 + n)))
            }
            1 => {
                body.remove(0);
                Ok(Frame::Input(body))
            }
            2 => Ok(Frame::Chunk(body.split_off(1))),
            k => bail!("unknown frame {k}"),
        }
    }
}

pub async fn read<R: AsyncRead + Unpin>(r: &mut R) -> Result<Frame> {
    let n = r.read_u32().await? as usize;
    if n == 0 || n > MAX {
        bail!("bad frame length {n}")
    }
    // Grow with what really arrives, so a lying length can't make us reserve memory.
    let mut body = Vec::with_capacity(n.min(CHUNK + 1));
    let got = r.take(n as u64).read_to_end(&mut body).await?;
    if got != n {
        bail!("link closed inside a frame")
    }
    Frame::decode(body)
}

pub async fn write<W: AsyncWrite + Unpin>(w: &mut W, f: &Frame) -> Result<()> {
    w.write_all(&f.encode()).await?;
    w.flush().await?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[tokio::test]
    async fn round_trip() {
        for f in [
            Frame::Msg(json!({"t":"clip","text":"héllo 🌊"}), vec![1, 2, 3]),
            Frame::Input(vec![9; 40]),
            Frame::Chunk(vec![7; CHUNK]),
            Frame::Input(vec![]),
        ] {
            let mut a = std::io::Cursor::new(f.encode());
            assert_eq!(read(&mut a).await.unwrap(), f);
        }
    }

    #[tokio::test]
    async fn hostile_frames_are_refused() {
        for bad in [
            vec![0, 0, 0, 0],
            vec![255, 255, 255, 255, 0],
            vec![0, 0, 0, 2, 9, 1],
            vec![0, 0, 0, 5, 0, 0, 0, 0, 99],
            vec![0, 0, 1, 0, 2, 1],
            vec![0, 0, 0, 6, 0, 0, 0, 0, 1, b'{'],
        ] {
            assert!(read(&mut std::io::Cursor::new(bad)).await.is_err());
        }
    }
}
