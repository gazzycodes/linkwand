//! What the webcam remembers between starts: a file of its own, beside the pictures and words it uses.
use anyhow::{bail, Context, Result};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use linkwand_studio::look::{ready_made, Backdrop, Look, Named, Settings, MADE};
use std::path::{Path, PathBuf};

/// Enough for anybody, and it keeps the list and the file small.
const MOST_SAVED: usize = 40;
const MOST_PICTURES: usize = 30;

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct Book {
    pub studio: Settings,
    /// Tilting the phone cuts to the desk.
    pub tilt: bool,
    /// A hand over the lens means away.
    pub cover: bool,
    /// The phone tells its owner when a program opens the camera.
    pub invite: bool,
    /// The first steps in the window have been read.
    pub met: bool,
    /// Where the phone's sound is played. Empty for the first virtual cable there is.
    pub mic: String,
}

impl Default for Book {
    fn default() -> Book {
        Book { studio: Settings::default(), tilt: true, cover: true, invite: true, met: false, mic: String::new() }
    }
}

impl Book {
    pub fn load(folder: &Path) -> Book {
        let text = std::fs::read(folder.join("studio.json")).unwrap_or_default();
        serde_json::from_slice(&text).unwrap_or_default()
    }

    pub fn save(&self, folder: &Path) -> Result<()> {
        std::fs::create_dir_all(folder)?;
        let new = folder.join("studio.json.new");
        std::fs::write(&new, serde_json::to_vec_pretty(self)?)?;
        std::fs::rename(new, folder.join("studio.json"))?;
        Ok(())
    }

    /// Changes only what `patch` names. Anything that makes no sense changes nothing at all.
    pub fn patch(&mut self, patch: &Value) -> Result<()> {
        let mut all = serde_json::to_value(&*self)?;
        merge(&mut all, patch);
        *self = serde_json::from_value(all).context("that isn't a setting")?;
        self.studio.saved.truncate(MOST_SAVED);
        Ok(())
    }

    /// Every look there is: the ready made ones, then one's own.
    pub fn looks(&self) -> Vec<Named> {
        let mut all = ready_made();
        all.extend(self.studio.saved.iter().cloned());
        all
    }

    /// The look behind a sample. `made-aurora` is the look of the moment with that scene behind it.
    pub fn look_for_sample(&self, id: &str) -> Option<Look> {
        if let Some(made) = id.strip_prefix("made-").filter(|m| MADE.contains(m)) {
            return Some(Look { backdrop: Backdrop::Made, made: made.into(), ..self.studio.look.clone() });
        }
        self.looks().into_iter().find(|n| n.id == id).map(|n| n.look)
    }

    pub fn use_look(&mut self, id: &str) -> Result<()> {
        let named = self.looks().into_iter().find(|n| n.id == id).context("That look is gone")?;
        // One's own picture and words stay, whatever the look.
        self.studio.look = named.look;
        self.studio.from = named.id;
        Ok(())
    }

    pub fn save_look(&mut self, name: &str) -> Result<String> {
        if self.studio.saved.len() >= MOST_SAVED {
            bail!("{MOST_SAVED} looks are saved. Delete one first.")
        }
        let name: String = name.trim().chars().take(40).collect();
        let name = if name.is_empty() { "My look".into() } else { name };
        let number = |n: &Named| n.id.strip_prefix("mine-").and_then(|n| n.parse::<u32>().ok());
        let next = self.studio.saved.iter().filter_map(number).max().unwrap_or(0) + 1;
        let id = format!("mine-{next}");
        self.studio.saved.push(Named { id: id.clone(), name, look: self.studio.look.clone() });
        self.studio.from = id.clone();
        Ok(id)
    }

    pub fn drop_look(&mut self, id: &str) {
        self.studio.saved.retain(|n| n.id != id)
    }
}

/// Lays `patch` over `all`, object by object. Lists and plain values are replaced whole.
fn merge(all: &mut Value, patch: &Value) {
    match (all, patch) {
        (Value::Object(all), Value::Object(patch)) => {
            for (k, v) in patch {
                merge(all.entry(k.clone()).or_insert(Value::Null), v)
            }
        }
        (all, patch) => *all = patch.clone(),
    }
}

/// Takes a picture in as a background. It's copied, so the original may move or go.
pub fn add_picture(folder: &Path, file: &Path) -> Result<String> {
    if pictures(folder).len() >= MOST_PICTURES {
        bail!("{MOST_PICTURES} pictures are here already. Delete one first.")
    }
    let mut reader = image::ImageReader::open(file)?.with_guessed_format()?;
    let mut limits = image::Limits::default();
    limits.max_alloc = Some(600 << 20);
    reader.limits(limits);
    let picture = reader.decode().context("LinkWand can't read that picture. JPG, PNG, WebP and BMP work.")?;
    let small = picture.thumbnail(2560, 2560).to_rgb8();
    let time = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH)?.as_millis();
    let name = format!("own-{time}.jpg");
    std::fs::create_dir_all(folder)?;
    let mut bytes = std::io::Cursor::new(vec![]);
    small.write_with_encoder(image::codecs::jpeg::JpegEncoder::new_with_quality(&mut bytes, 88))?;
    std::fs::write(folder.join(&name), bytes.into_inner())?;
    Ok(name)
}

/// The backgrounds somebody took in, oldest first.
pub fn pictures(folder: &Path) -> Vec<String> {
    let files = std::fs::read_dir(folder).into_iter().flatten().flatten();
    let mut names: Vec<String> = files.filter_map(|f| f.file_name().into_string().ok()).filter(|n| is_own(n)).collect();
    names.sort();
    names
}

/// The full name of a background, if it is one. Nothing else in the folder can be reached this way.
pub fn picture(folder: &Path, name: &str) -> Option<PathBuf> {
    is_own(name).then(|| folder.join(name)).filter(|p| p.is_file())
}

fn is_own(name: &str) -> bool {
    let number = name.strip_prefix("own-").and_then(|n| n.strip_suffix(".jpg"));
    number.is_some_and(|n| !n.is_empty() && n.bytes().all(|b| b.is_ascii_digit()))
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn a_patch_changes_only_what_it_names() {
        let mut b = Book::default();
        b.patch(&json!({"studio": {"look": {"blur": 0.9}}, "tilt": false})).unwrap();
        assert_eq!((b.studio.look.blur, b.tilt, b.cover), (0.9, false, true));
        let before = b.clone();
        assert!(b.patch(&json!({"studio": {"look": {"blur": "a lot"}}})).is_err());
        assert_eq!(b, before);
    }

    #[test]
    fn own_looks_come_and_go() {
        let mut b = Book::default();
        b.use_look("dusk").unwrap();
        b.studio.look.blur = 0.1;
        let id = b.save_look("  Evening ").unwrap();
        b.use_look("noir").unwrap();
        b.use_look(&id).unwrap();
        assert_eq!((b.studio.look.blur, b.studio.saved[0].name.as_str()), (0.1, "Evening"));
        b.drop_look(&id);
        assert!(b.use_look(&id).is_err());
    }

    #[test]
    fn it_survives_a_restart_and_a_broken_file() {
        let folder = tempfile::tempdir().unwrap();
        let mut b = Book::default();
        b.use_look("comic").unwrap();
        b.save(folder.path()).unwrap();
        assert_eq!(Book::load(folder.path()), b);
        std::fs::write(folder.path().join("studio.json"), "{\"studio\":").unwrap();
        assert_eq!(Book::load(folder.path()), Book::default());
    }

    #[test]
    fn only_backgrounds_can_be_reached_by_name() {
        let folder = tempfile::tempdir().unwrap();
        let source = folder.path().join("wide.png");
        image::RgbImage::from_pixel(3000, 1000, image::Rgb([9, 90, 200])).save(&source).unwrap();
        let name = add_picture(folder.path(), &source).unwrap();
        let taken = image::open(picture(folder.path(), &name).unwrap()).unwrap();
        assert_eq!((taken.width(), taken.height()), (2560, 853));
        for bad in ["wide.png", "../studio.json", "own-.jpg", "own-1/../../x.jpg", "studio.json"] {
            assert_eq!(picture(folder.path(), bad), None, "{bad}");
        }
        assert!(add_picture(folder.path(), &folder.path().join("nothing.png")).is_err());
    }
}
