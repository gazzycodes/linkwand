//! The webcam's line: the phone sends its camera over it, already compressed, and hears back what to do.
//!
//! Only the phone opens this line, so the camera can't be started from the PC. Each picture, and each piece of sound
//! once the microphone is on, is one `Chunk` that starts with a small `Head`. Everything else is an ordinary message.
use crate::files;
use crate::frame::{self, Frame};
use anyhow::{bail, Result};
use serde_json::{json, Value};
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncRead, AsyncWrite};
use tokio::sync::mpsc;
use tokio::time::timeout;

/// Sends a message to the phone. It fails silently once the phone is gone.
pub type Back = Box<dyn Fn(Value, Vec<u8>) + Send + Sync>;

/// What the PC does with the phone's camera.
pub trait Cam: Send + Sync + 'static {
    /// A phone went live. Returns the number of this run, and what the phone should know first.
    fn start(&self, phone: &str, format: &Value, back: Back) -> Result<(u64, Value)>;
    /// One compressed picture, or a piece of sound: 48000 samples a second, two bytes each.
    fn picture(&self, run: u64, head: Head, coded: Vec<u8>);
    /// Something else the phone said during its run.
    fn heard(&self, run: u64, v: &Value);
    fn end(&self, run: u64);
    /// Ends whatever runs, and tells the phone why.
    fn stop(&self, why: &str);
    /// A question or a wish from the window.
    fn ui(&self, v: &Value) -> Result<Value>;
    /// What the window shows.
    fn state(&self) -> Value;
}

/// What comes before the bytes of a picture.
#[derive(Clone, Copy, Debug, PartialEq, Default)]
pub struct Head {
    /// It can be read without the ones before it.
    pub key: bool,
    /// Taken by the camera on the side of the screen.
    pub front: bool,
    /// Quarter turns clockwise that make it upright.
    pub turn: u8,
    /// This is sound. Its `number` is then when it was taken, in the phone's milliseconds.
    pub sound: bool,
    /// When a picture was taken, the lower half of the phone's milliseconds. 0 when the phone doesn't say.
    pub taken: u16,
    pub number: u32,
}

impl Head {
    pub const SIZE: usize = 8;

    pub fn encode(self) -> [u8; Head::SIZE] {
        let (n, t) = (self.number.to_be_bytes(), self.taken.to_be_bytes());
        let marks = self.key as u8 | (self.front as u8) << 1 | (self.sound as u8) << 2;
        [marks, self.turn, t[0], t[1], n[0], n[1], n[2], n[3]]
    }

    /// Takes the head off the front of a chunk.
    pub fn split(mut chunk: Vec<u8>) -> Result<(Head, Vec<u8>)> {
        if chunk.len() <= Head::SIZE {
            bail!("a picture without a picture")
        }
        let coded = chunk.split_off(Head::SIZE);
        let number = u32::from_be_bytes([chunk[4], chunk[5], chunk[6], chunk[7]]);
        let marks = |bit: u8| chunk[0] & bit != 0;
        let taken = u16::from_be_bytes([chunk[2], chunk[3]]);
        Ok((Head { key: marks(1), front: marks(2), sound: marks(4), turn: chunk[1] % 4, taken, number }, coded))
    }
}

/// Lives as long as one run of the phone's camera.
pub async fn serve<T: AsyncRead + AsyncWrite + Unpin + Send + 'static>(
    line: T,
    cam: Arc<dyn Cam>,
    phone: &str,
    op: &Value,
) -> Result<()> {
    let (mut read, mut write) = tokio::io::split(line);
    let (tx, mut rx) = mpsc::unbounded_channel::<Frame>();
    let back = tx.clone();
    let (run, first) = match cam.start(phone, op, Box::new(move |v, blob| drop(back.send(Frame::Msg(v, blob))))) {
        Ok(begun) => begun,
        Err(e) => {
            frame::write(&mut write, &Frame::msg(json!({"err": format!("{e:#}")}))).await?;
            let _ = timeout(Duration::from_secs(2), files::message(&mut read)).await;
            return Err(e);
        }
    };
    let writer = tokio::spawn(async move {
        frame::write(&mut write, &Frame::msg(first)).await?;
        while let Some(f) = rx.recv().await {
            let last = matches!(&f, Frame::Msg(v, _) if v["t"] == "stop");
            frame::write(&mut write, &f).await?;
            if last {
                break;
            }
        }
        anyhow::Ok(())
    });
    let end = hear(&mut read, &*cam, run, &tx).await;
    cam.end(run);
    writer.abort();
    end
}

async fn hear<R: AsyncRead + Unpin>(
    read: &mut R,
    cam: &dyn Cam,
    run: u64,
    back: &mpsc::UnboundedSender<Frame>,
) -> Result<()> {
    loop {
        // A live phone says something at least every second, also while nobody looks.
        match timeout(Duration::from_secs(8), frame::read(read)).await {
            Ok(Ok(Frame::Chunk(b))) => {
                let (head, coded) = Head::split(b)?;
                cam.picture(run, head, coded)
            }
            Ok(Ok(Frame::Msg(v, _))) if v["t"] == "bye" => return Ok(()),
            Ok(Ok(Frame::Msg(v, _))) => {
                // So that the phone notices a PC that went to sleep or lost its network without a word.
                if v["t"] == "about" {
                    let _ = back.send(Frame::msg(json!({"t": "here"})));
                }
                cam.heard(run, &v)
            }
            Ok(Ok(Frame::Input(_))) => bail!("a mouse on the camera's line"),
            Ok(Err(e)) => return Err(e),
            Err(_) => bail!("the camera went quiet"),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn heads_survive_the_trip() {
        for (key, front, turn, number) in [(true, false, 0, 0), (false, true, 3, u32::MAX), (true, true, 1, 77)] {
            let head = Head { key, front, turn, sound: number == 77, taken: 60_000, number };
            let mut chunk = head.encode().to_vec();
            chunk.extend([1, 2, 3]);
            assert_eq!(Head::split(chunk).unwrap(), (head, vec![1, 2, 3]));
        }
        assert!(Head::split(vec![1, 0, 0, 0, 0, 0, 0, 0]).is_err());
        assert!(Head::split(vec![]).is_err());
    }
}
