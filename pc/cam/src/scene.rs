//! Which scene is on. The phone's posture and a hand over the lens change it by themselves, and a button always wins
//! until the phone moves again.
use sidekick_studio::look::Scene;
use std::time::{Duration, Instant};

/// How long the lens has to be covered, so a finger that slips doesn't count.
const COVERED: Duration = Duration::from_millis(450);

#[derive(Default)]
pub struct Director {
    /// Which way the phone's camera looks: ahead, down at the desk, or up at nothing.
    looks: Scene,
    /// What somebody chose with a button.
    chosen: Option<Scene>,
    dark_since: Option<Instant>,
    /// It has seen something, so darkness now means a hand and not a dark room.
    has_seen: bool,
    covered: bool,
}

/// Which of them may change the scene by themselves.
#[derive(Clone, Copy)]
pub struct Allowed {
    pub tilt: bool,
    pub cover: bool,
}

impl Director {
    pub fn scene(&self, may: Allowed) -> Scene {
        if let Some(chosen) = self.chosen {
            return chosen;
        }
        if may.cover && self.covered {
            return Scene::Away;
        }
        if may.tilt {
            self.looks
        } else {
            Scene::Face
        }
    }

    pub fn choose(&mut self, scene: Scene, may: Allowed) {
        self.chosen = None;
        // Choosing what would be on anyway hands control back to the phone.
        if self.scene(may) != scene {
            self.chosen = Some(scene)
        }
    }

    /// The phone was moved.
    pub fn moved(&mut self, looks: Scene) {
        if looks != self.looks {
            self.looks = looks;
            self.chosen = None
        }
    }

    pub fn saw(&mut self, dark: bool, now: Instant) {
        if !dark {
            self.has_seen = true;
            self.dark_since = None;
            if self.covered {
                self.covered = false;
                self.chosen = None
            }
        } else if self.has_seen && !self.covered {
            let since = *self.dark_since.get_or_insert(now);
            if now - since >= COVERED {
                self.covered = true;
                self.chosen = None
            }
        }
    }

    /// Whether the phone itself says that it looks at the desk.
    pub fn looks_down(&self) -> bool {
        self.looks == Scene::Desk
    }

    pub fn is_chosen(&self) -> bool {
        self.chosen.is_some()
    }

    pub fn is_covered(&self) -> bool {
        self.covered
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const ALL: Allowed = Allowed { tilt: true, cover: true };

    #[test]
    fn tilting_cuts_to_the_desk_and_back() {
        let mut d = Director::default();
        d.moved(Scene::Desk);
        assert_eq!(d.scene(ALL), Scene::Desk);
        d.moved(Scene::Face);
        assert_eq!(d.scene(ALL), Scene::Face);
        d.moved(Scene::Desk);
        assert_eq!(d.scene(Allowed { tilt: false, cover: true }), Scene::Face);
    }

    #[test]
    fn a_button_wins_until_the_phone_moves() {
        let mut d = Director::default();
        d.choose(Scene::Away, ALL);
        d.moved(Scene::Face);
        assert_eq!(d.scene(ALL), Scene::Away, "nothing moved");
        d.moved(Scene::Desk);
        assert_eq!(d.scene(ALL), Scene::Desk);
        d.choose(Scene::Face, ALL);
        assert!(d.is_chosen());
        d.choose(Scene::Desk, ALL);
        assert!(!d.is_chosen(), "the phone says desk anyway");
    }

    #[test]
    fn a_hand_over_the_lens_means_away_but_a_dark_room_does_not() {
        let start = Instant::now();
        let at = |ms: u64| start + Duration::from_millis(ms);
        let mut d = Director::default();
        d.saw(true, at(0));
        d.saw(true, at(5000));
        assert_eq!(d.scene(ALL), Scene::Face, "it was dark from the start");
        d.saw(false, at(5100));
        d.saw(true, at(5200));
        d.saw(true, at(5400));
        assert_eq!(d.scene(ALL), Scene::Face, "too short");
        d.saw(true, at(5700));
        assert_eq!(d.scene(ALL), Scene::Away);
        d.saw(false, at(5800));
        assert_eq!(d.scene(ALL), Scene::Face);
    }
}
