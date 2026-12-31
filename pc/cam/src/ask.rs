//! What the window can ask for. Everything starts with `cam:`.
use crate::book;
use crate::room::{Job, Room};
use anyhow::{bail, Context, Result};
use base64::Engine;
use linkwand_core::cam::Cam;
use linkwand_studio::look::{Scene, REACTIONS};
use serde_json::{json, Value};
use std::path::Path;

/// The words the window draws, and nothing else, may be written this way.
const WORDS: [&str; 2] = ["tag", "away"];

pub fn answer(room: &Room, v: &Value) -> Result<Value> {
    let text = |k: &str| v[k].as_str().unwrap_or("");
    let folder = &room.parts.folder;
    match text("do") {
        "cam:state" => return Ok(room.state()),
        "cam:set" => {
            room.change(|i| i.book.patch(&v["patch"]).map(|_| i.changed()))?;
            if v["patch"]["mic"].is_string() {
                room.move_sound()
            }
        }
        "cam:look" => room.change(|i| i.book.use_look(text("id")).map(|_| i.changed()))?,
        "cam:save" => {
            let id = room.change(|i| i.book.save_look(text("name")).inspect(|_| i.changed()))?;
            return Ok(json!(id));
        }
        "cam:drop" => room.change(|i| {
            i.book.drop_look(text("id"));
            i.changed()
        }),
        "cam:react" => {
            let kind = REACTIONS.iter().find(|r| **r == text("kind")).context("no such reaction")?;
            room.change(|i| i.add(Job::React(kind.to_string())))
        }
        "cam:scene" => {
            let scene: Scene = serde_json::from_value(v["to"].clone()).context("no such scene")?;
            room.change(|i| i.choose(scene))
        }
        "cam:phone" if v["v"]["zoom"].is_number() => {
            let to = v["v"]["zoom"].as_f64().unwrap_or(1.0) as f32;
            if !room.change(|i| i.zoom(to)) {
                bail!("The phone's camera isn't on")
            }
        }
        "cam:phone" => {
            if !room.to_phone(v["v"].clone()) {
                bail!("The phone's camera isn't on")
            }
        }
        // Off from here, and on only at the phone: nobody at this PC can start to listen.
        "cam:mute" => {
            room.to_phone(json!({"mic": false}));
            room.mute()
        }
        "cam:outlets" => room.find_outlets(),
        "cam:level" => return Ok(json!(room.sound_level())),
        "cam:want" => room.invite(""),
        "cam:stop" => room.stop("Stopped on the PC"),
        "cam:picture" => {
            let name = book::add_picture(folder, Path::new(text("path")))?;
            use_picture(room, &name)?;
            return Ok(json!(name));
        }
        "cam:drop_picture" => {
            let file = book::picture(folder, text("name")).context("That picture is gone")?;
            std::fs::remove_file(file)?;
            room.change(|i| i.changed())
        }
        "cam:words" => {
            let name = WORDS.iter().find(|w| **w == text("name")).context("no such words")?;
            let data = base64::engine::general_purpose::STANDARD.decode(text("data"))?;
            write_words(folder, name, &data)?;
            room.change(|i| i.changed())
        }
        "cam:show" => return room.parts.show.ask(&v["v"]),
        x => bail!("unknown: {x}"),
    }
    Ok(Value::Null)
}

fn use_picture(room: &Room, name: &str) -> Result<()> {
    let patch = json!({"studio": {"look": {"backdrop": "picture", "picture": name}}});
    room.change(|i| i.book.patch(&patch).map(|_| i.changed()))
}

/// Keeps drawn words as a picture. No data means none.
fn write_words(folder: &Path, name: &str, data: &[u8]) -> Result<()> {
    let file = folder.join(format!("{name}.png"));
    if data.is_empty() {
        let _ = std::fs::remove_file(file);
        return Ok(());
    }
    let picture = image::load_from_memory_with_format(data, image::ImageFormat::Png)?;
    if picture.width() > 2560 || picture.height() > 1440 {
        bail!("too large")
    }
    std::fs::create_dir_all(folder)?;
    std::fs::write(file, data)?;
    Ok(())
}
