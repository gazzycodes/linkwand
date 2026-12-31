//! What can be set: the look of the picture, what is shown of it, and what lies on top.
use serde::{Deserialize, Serialize};

pub const MADE: [&str; 9] = ["aurora", "dusk", "grid", "stars", "softbox", "waves", "city", "green", "colours"];
pub const STYLES: [&str; 9] = ["none", "film", "noir", "neon", "dream", "hologram", "comic", "heat", "glitch"];
pub const EDGES: [&str; 4] = ["none", "glow", "line", "sticker"];
pub const AIR: [&str; 5] = ["none", "snow", "embers", "rain", "bubbles"];
pub const FRAMES: [&str; 5] = ["none", "card", "circle", "neon", "cinema"];
pub const REACTIONS: [&str; 4] = ["hearts", "confetti", "stars", "fireworks"];

/// The place of a name in its list. A name nobody knows, from a newer version perhaps, counts as the first.
pub fn number(list: &[&str], name: &str) -> f32 {
    list.iter().position(|n| *n == name).unwrap_or(0) as f32
}

#[derive(Serialize, Deserialize, Clone, Copy, Debug, PartialEq, Default)]
#[serde(rename_all = "lowercase")]
pub enum Backdrop {
    /// The room as it is.
    #[default]
    Real,
    Blur,
    /// A picture of one's own.
    Picture,
    /// One of the scenes in `MADE`.
    Made,
}

/// Everything here may be combined with everything else. Amounts go from 0 to 1, or from -1 to 1 where both ways make
/// sense.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct Look {
    pub backdrop: Backdrop,
    pub blur: f32,
    pub made: String,
    /// The name of a file in the studio's own folder.
    pub picture: String,
    pub exposure: f32,
    pub contrast: f32,
    pub colour: f32,
    pub warmth: f32,
    /// A soft lamp on the face, and the side it stands on.
    pub lamp: f32,
    pub side: f32,
    pub skin: f32,
    pub sharp: f32,
    pub corners: f32,
    pub grain: f32,
    pub style: String,
    pub strength: f32,
    pub edge: String,
    pub edge_size: f32,
    pub air: String,
    pub air_size: f32,
    pub air_front: bool,
    pub frame: String,
    pub first: String,
    pub second: String,
}

impl Default for Look {
    fn default() -> Look {
        let none = || "none".to_string();
        Look {
            backdrop: Backdrop::Real,
            blur: 0.55,
            made: "aurora".into(),
            picture: String::new(),
            exposure: 0.0,
            contrast: 0.0,
            colour: 0.0,
            warmth: 0.0,
            lamp: 0.0,
            side: 0.0,
            skin: 0.0,
            sharp: 0.0,
            corners: 0.0,
            grain: 0.0,
            style: none(),
            strength: 1.0,
            edge: none(),
            edge_size: 0.6,
            air: none(),
            air_size: 0.5,
            air_front: true,
            frame: none(),
            first: "#35e0ff".into(),
            second: "#9a6bff".into(),
        }
    }
}

impl Look {
    /// Whether the person has to be told from the room.
    pub fn cuts(&self) -> bool {
        self.backdrop != Backdrop::Real || self.edge != "none" || self.air != "none" || self.lamp > 0.01
    }
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Named {
    pub id: String,
    pub name: String,
    pub look: Look,
}

/// The looks that come with the app. Each is a starting point, and all of its parts can be changed.
pub fn ready_made() -> Vec<Named> {
    let base = Look::default;
    let named = |id: &str, name: &str, look: Look| Named { id: id.into(), name: name.into(), look };
    let colours = |first: &str, second: &str| (first.to_string(), second.to_string());
    let paint = |look: Look, first: &str, second: &str| {
        let (first, second) = colours(first, second);
        Look { first, second, ..look }
    };
    let made = |scene: &str| Look { backdrop: Backdrop::Made, made: scene.into(), ..base() };
    vec![
        named("natural", "Natural", base()),
        named("soft", "Soft office", Look { backdrop: Backdrop::Blur, lamp: 0.35, skin: 0.3, sharp: 0.2, ..base() }),
        named(
            "studio",
            "Studio",
            paint(
                Look { lamp: 0.55, skin: 0.35, sharp: 0.25, contrast: 0.12, ..made("softbox") },
                "#a9c8ff",
                "#ffb27a",
            ),
        ),
        named(
            "aura",
            "Aura",
            Look {
                backdrop: Backdrop::Blur,
                blur: 0.8,
                exposure: -0.1,
                edge: "glow".into(),
                edge_size: 0.75,
                ..base()
            },
        ),
        named(
            "aurora",
            "Northern lights",
            paint(Look { lamp: 0.2, edge: "glow".into(), edge_size: 0.35, ..made("aurora") }, "#3dffb0", "#7a6bff"),
        ),
        named(
            "synth",
            "Synthwave",
            paint(
                Look { edge: "glow".into(), edge_size: 0.6, style: "neon".into(), strength: 0.35, ..made("grid") },
                "#31e6ff",
                "#ff4fa8",
            ),
        ),
        named(
            "city",
            "City rain",
            paint(
                Look { lamp: 0.25, warmth: -0.15, air: "rain".into(), air_size: 0.4, ..made("city") },
                "#4fc3ff",
                "#ff5c8a",
            ),
        ),
        named(
            "space",
            "Deep space",
            paint(Look { edge: "line".into(), edge_size: 0.3, ..made("stars") }, "#4f7bff", "#c45cff"),
        ),
        named("dusk", "Golden hour", paint(Look { warmth: 0.45, lamp: 0.3, ..made("dusk") }, "#ffb057", "#ff4f7b")),
        named(
            "film",
            "Film",
            Look {
                backdrop: Backdrop::Blur,
                blur: 0.4,
                style: "film".into(),
                frame: "cinema".into(),
                corners: 0.45,
                grain: 0.35,
                ..base()
            },
        ),
        named(
            "noir",
            "Noir",
            Look { style: "noir".into(), corners: 0.7, grain: 0.45, lamp: 0.4, side: 0.8, contrast: 0.2, ..base() },
        ),
        named(
            "dream",
            "Dream",
            paint(
                Look {
                    backdrop: Backdrop::Blur,
                    blur: 0.7,
                    style: "dream".into(),
                    skin: 0.6,
                    air: "bubbles".into(),
                    air_size: 0.3,
                    air_front: false,
                    ..base()
                },
                "#ffd1e6",
                "#bcd4ff",
            ),
        ),
        named(
            "hologram",
            "Hologram",
            paint(
                Look {
                    backdrop: Backdrop::Made,
                    made: "colours".into(),
                    style: "hologram".into(),
                    edge: "glow".into(),
                    edge_size: 0.7,
                    ..base()
                },
                "#39d8ff",
                "#04121f",
            ),
        ),
        named(
            "comic",
            "Comic",
            paint(
                Look { style: "comic".into(), edge: "sticker".into(), edge_size: 0.5, ..made("colours") },
                "#ffcf3f",
                "#ff5a6e",
            ),
        ),
        named(
            "sticker",
            "Sticker",
            paint(Look { edge: "sticker".into(), edge_size: 0.8, ..made("waves") }, "#7dffb0", "#2fb7c9"),
        ),
        named(
            "winter",
            "Winter",
            Look { backdrop: Backdrop::Blur, blur: 0.6, warmth: -0.25, air: "snow".into(), air_size: 0.7, ..base() },
        ),
    ]
}

/// Which part of the camera's picture is shown.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct Framing {
    /// Keeps the face in place while the person moves.
    pub follow: bool,
    /// 0 shows everything there is, 1 comes close.
    pub close: f32,
    pub x: f32,
    pub y: f32,
    pub mirror: bool,
}

impl Default for Framing {
    fn default() -> Framing {
        Framing { follow: false, close: 0.0, x: 0.0, y: 0.0, mirror: false }
    }
}

/// What the camera shows when it looks down at the desk.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct Desk {
    /// Quarter turns on top of how the phone is held.
    pub turn: u8,
    pub close: f32,
}

impl Default for Desk {
    fn default() -> Desk {
        // A phone that stands across the desk and leans over sees everything upside down.
        Desk { turn: 2, close: 0.0 }
    }
}

#[derive(Serialize, Deserialize, Clone, Copy, Debug, PartialEq, Eq, Default)]
#[serde(rename_all = "lowercase")]
pub enum Scene {
    #[default]
    Face,
    Desk,
    /// Nobody to see: a card that says so.
    Away,
}

/// The words on top of the picture. The window draws them, because it knows every script and every font.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct Tag {
    pub on: bool,
    pub name: String,
    pub line: String,
    pub style: String,
    pub right: bool,
}

impl Default for Tag {
    fn default() -> Tag {
        Tag { on: false, name: String::new(), line: String::new(), style: "glass".into(), right: false }
    }
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct Settings {
    pub look: Look,
    /// Which of the ready made or saved looks this one started from.
    pub from: String,
    pub saved: Vec<Named>,
    pub framing: Framing,
    pub desk: Desk,
    pub tag: Tag,
    pub away: String,
    /// In a dark room: takes out grain and lifts the picture a little.
    pub evening: bool,
    /// The height of the picture other programs get: 720 or 1080.
    pub lines: u32,
    /// Pictures a second: 30 or 60.
    pub rate: u32,
}

impl Default for Settings {
    fn default() -> Settings {
        Settings {
            look: Look::default(),
            from: "natural".into(),
            saved: vec![],
            framing: Framing::default(),
            desk: Desk::default(),
            tag: Tag::default(),
            away: "Back in a moment".into(),
            evening: true,
            lines: 1080,
            rate: 30,
        }
    }
}

impl Settings {
    pub fn canvas(&self) -> (u32, u32) {
        if self.lines == 720 {
            (1280, 720)
        } else {
            (1920, 1080)
        }
    }
}

/// `#rrggbb` as numbers from 0 to 1.
pub fn colour(text: &str) -> [f32; 4] {
    let hex = text.trim_start_matches('#');
    let part = |i: usize| hex.get(i..i + 2).and_then(|p| u8::from_str_radix(p, 16).ok()).unwrap_or(200);
    [part(0) as f32 / 255.0, part(2) as f32 / 255.0, part(4) as f32 / 255.0, 1.0]
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_ready_made_look_uses_names_that_exist() {
        for n in ready_made() {
            let l = &n.look;
            assert!(MADE.contains(&l.made.as_str()) && STYLES.contains(&l.style.as_str()), "{}", n.id);
            assert!(EDGES.contains(&l.edge.as_str()) && AIR.contains(&l.air.as_str()), "{}", n.id);
            assert!(FRAMES.contains(&l.frame.as_str()), "{}", n.id);
        }
    }

    #[test]
    fn settings_survive_missing_and_unknown_parts() {
        let s: Settings = serde_json::from_str(r##"{"look":{"blur":0.2,"later":true},"rate":60}"##).unwrap();
        assert_eq!((s.look.blur, s.rate, s.lines), (0.2, 60, 1080));
        assert_eq!(number(&STYLES, "from the future"), 0.0);
        assert_eq!(colour("#ff8000"), [1.0, 128.0 / 255.0, 0.0, 1.0]);
        assert_eq!(colour("nonsense")[3], 1.0);
    }
}
