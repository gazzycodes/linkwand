//! One zoom, done by whoever does it better. The phone's lens only comes closer to the middle of its picture, and
//! somebody who sits beside that is soon out of it, where nothing here can find them again. So with a person in front
//! of the camera the phone shows everything, and the framing here comes closer to them. A desk, or a thing before the
//! back camera, gets the lens itself, which shows more detail.
use serde_json::{json, Value};
use std::time::{Duration, Instant};

/// How far the framing comes closer. More would only show larger pixels.
const CLOSE: f32 = linkwand_studio::aim::NEAREST;
/// The same for a lens.
const LENS: f32 = 10.0;
/// So long after a touch on the slider somebody who is found in the picture is who was meant.
const MEANT: Duration = Duration::from_secs(2);

pub struct Zoom {
    /// The phone and lens this is for.
    of: (String, Value),
    face: f32,
    desk: f32,
    front: bool,
    least: f32,
    most: f32,
    /// The back camera shows somebody, so it's them who should come closer.
    person: bool,
    touched: Option<Instant>,
    /// What the phone's lens does right now, as far as known here.
    lens: f32,
}

impl Default for Zoom {
    fn default() -> Zoom {
        Zoom {
            of: Default::default(),
            face: 1.0,
            desk: 1.0,
            front: false,
            least: 1.0,
            most: 1.0,
            person: false,
            touched: None,
            lens: 1.0,
        }
    }
}

impl Zoom {
    /// The phone told about its lens. Another lens or phone starts from the beginning.
    pub fn told(&mut self, phone: &str, about: &Value) {
        let of = (phone.to_string(), about["lens"].clone());
        let number = |k: &str| about[k].as_f64().filter(|v| v.is_finite() && *v > 0.0).map_or(1.0, |v| v as f32);
        if self.of != of {
            *self = Zoom { of, lens: number("zoom"), ..Zoom::default() }
        }
        self.front = about["front"] == true;
        self.least = number("least").min(1.0);
        self.most = number("most").clamp(1.0, LENS)
    }

    /// The phone's camera started anew, and says how its lens stands.
    pub fn starts(&mut self, phone: &str, about: &Value) {
        self.told(phone, about);
        self.lens = about["zoom"].as_f64().map_or(1.0, |v| v as f32)
    }

    pub fn ask(&mut self, to: f32, desk: bool, seen: bool) {
        if !to.is_finite() {
            return;
        }
        let (least, most) = self.range(desk);
        let to = to.clamp(least, most);
        if desk {
            self.desk = to
        } else {
            self.person = seen;
            self.face = to;
            self.touched = Some(Instant::now())
        }
    }

    /// It's still open whether a person is meant, so it's worth looking for one.
    pub fn wonders(&self) -> bool {
        !self.front && !self.person && self.face > 1.0 && self.touched.is_some_and(|t| t.elapsed() < MEANT)
    }

    /// Somebody was found in the picture. True when that changes who zooms.
    pub fn sees(&mut self) -> bool {
        let new = self.wonders();
        self.person |= new;
        new
    }

    fn follows(&self, desk: bool) -> bool {
        !desk && (self.front || self.person)
    }

    /// How much closer the framing comes. A slider made for a lens that goes further is still useful all the way.
    pub fn near(&self, desk: bool) -> f32 {
        if !self.follows(desk) {
            return 1.0;
        }
        let (face, (_, most)) = (self.face.max(1.0), self.range(desk));
        if most > CLOSE {
            face.powf(CLOSE.ln() / most.ln())
        } else {
            face
        }
    }

    /// What the phone's lens should do, when it does something else now.
    pub fn for_lens(&mut self, desk: bool) -> Option<f32> {
        let to = match desk {
            true => self.desk,
            _ if self.follows(desk) => self.face.min(1.0),
            _ => self.face,
        };
        (to != self.lens).then(|| {
            self.lens = to;
            to
        })
    }

    fn range(&self, desk: bool) -> (f32, f32) {
        (self.least, if self.front && !desk { CLOSE } else { self.most })
    }

    /// What a slider shows.
    pub fn state(&self, desk: bool) -> Value {
        let (least, most) = self.range(desk);
        json!({
            "at": if desk { self.desk } else { self.face },
            "least": least,
            "most": most,
            "person": self.follows(desk)
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn zoom(front: bool) -> Zoom {
        let mut z = Zoom::default();
        z.starts("phone", &json!({"lens": "1", "front": front, "zoom": 1.0, "least": 1.0, "most": 8.0}));
        z
    }

    #[test]
    fn a_face_comes_closer_here_and_the_lens_shows_everything() {
        let mut z = zoom(true);
        z.ask(3.0, false, false);
        assert_eq!((z.near(false), z.for_lens(false)), (3.0, None));
        z.ask(9.0, false, false);
        assert_eq!(z.near(false), CLOSE);
    }

    #[test]
    fn a_wide_lens_still_goes_wide() {
        let mut z = Zoom::default();
        z.starts("phone", &json!({"lens": "1", "front": true, "zoom": 1.0, "least": 0.5, "most": 8.0}));
        z.ask(0.6, false, true);
        assert_eq!((z.near(false), z.for_lens(false)), (1.0, Some(0.6)));
    }

    #[test]
    fn a_thing_before_the_back_camera_gets_the_lens() {
        let mut z = zoom(false);
        z.ask(5.0, false, false);
        assert_eq!((z.near(false), z.for_lens(false)), (1.0, Some(5.0)));
        assert_eq!(z.for_lens(false), None);
        // Somebody turns up right then, so they were meant.
        assert!(z.sees() && !z.sees());
        assert!(z.near(false) > 2.5 && z.near(false) < CLOSE);
        assert_eq!(z.for_lens(false), Some(1.0));
        z.ask(8.0, false, true);
        assert!((z.near(false) - CLOSE).abs() < 0.001);
    }

    #[test]
    fn who_walks_by_later_changes_nothing() {
        let mut z = zoom(false);
        z.ask(5.0, false, false);
        z.touched = Instant::now().checked_sub(MEANT * 2);
        assert!(z.touched.is_none() || !z.sees());
    }

    #[test]
    fn the_desk_has_its_own() {
        let mut z = zoom(true);
        z.ask(2.0, false, true);
        assert_eq!((z.near(true), z.for_lens(true)), (1.0, None));
        z.ask(3.0, true, false);
        assert_eq!((z.near(true), z.for_lens(true)), (1.0, Some(3.0)));
        assert_eq!((z.near(false), z.for_lens(false)), (2.0, Some(1.0)));
    }

    #[test]
    fn it_survives_a_short_break_but_not_another_lens() {
        let mut z = zoom(true);
        z.ask(2.0, false, true);
        z.starts("phone", &json!({"lens": "1", "front": true, "zoom": 1.0, "least": 1.0, "most": 8.0}));
        assert_eq!(z.near(false), 2.0);
        z.told("phone", &json!({"lens": "0", "front": false, "zoom": 1.0, "least": 1.0, "most": 8.0}));
        assert_eq!((z.near(false), z.for_lens(false)), (1.0, None));
    }
}
