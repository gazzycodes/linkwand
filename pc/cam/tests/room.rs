//! The whole room with a phone, programs and a window made of tests. The drawing is real, so it needs a graphics card
//! or a stand-in for one.
use linkwand_cam::{Eyes, Parts, Picture, Room, Show, Watcher};
use linkwand_core::cam::{Cam, Head};
use linkwand_studio::figure::Figure;
use linkwand_studio::out::Out;
use serde_json::{json, Value};
use std::path::Path;
use std::sync::{Arc, Condvar, Mutex};
use std::time::{Duration, Instant};

/// "Reads" pictures of one byte: the drawn person, or darkness, or an error.
struct Pretend(Figure);

impl Eyes for Pretend {
    fn read(&mut self, coded: &[u8], into: &mut Picture) -> anyhow::Result<bool> {
        let f = self.0.frame();
        (into.width, into.height, into.stride, into.colours) = (f.width, f.height, f.stride, f.colours);
        (into.light, into.tint) = (f.light.to_vec(), f.tint.to_vec());
        match coded[0] {
            b'd' => into.light.fill(3),
            b'x' => anyhow::bail!("broken"),
            _ => {}
        }
        Ok(true)
    }
}

#[derive(Default)]
struct Stage {
    shown: Mutex<(u32, Out)>,
    looking: Mutex<Vec<Watcher>>,
    bell: Condvar,
}

impl Show for Stage {
    fn show(&self, picture: &Out) {
        let mut s = self.shown.lock().unwrap();
        s.0 += 1;
        s.1.clone_from(picture)
    }

    fn watchers(&self) -> Vec<Watcher> {
        self.looking.lock().unwrap().clone()
    }

    fn wait(&self, most: Duration) {
        drop(self.bell.wait_timeout(self.looking.lock().unwrap(), most.min(Duration::from_millis(50))))
    }
}

struct Set {
    room: Arc<Room>,
    stage: Arc<Stage>,
    phones: Arc<Mutex<Vec<Value>>>,
    phone: Arc<Mutex<Vec<Value>>>,
    run: u64,
    number: u32,
    _folder: tempfile::TempDir,
}

fn set() -> Set {
    let folder = tempfile::tempdir().unwrap();
    let stage = Arc::new(Stage::default());
    let phones = Arc::new(Mutex::new(vec![]));
    let heard = phones.clone();
    let parts = Parts {
        folder: folder.path().into(),
        show: stage.clone(),
        speakers: Arc::new(linkwand_cam::Mute),
        eyes: Box::new(|| Ok(Box::new(Pretend(Figure::new(640, 360))))),
        window: Box::new(|_| {}),
        phones: Box::new(move |v| heard.lock().unwrap().push(v)),
    };
    let phone = Arc::default();
    Set { room: Room::open(parts), stage, phones, phone, run: 0, number: 0, _folder: folder }
}

impl Set {
    fn live(&mut self) {
        let heard = self.phone.clone();
        let (run, first) =
            self.room.start("Test phone", &json!({}), Box::new(move |v, _| heard.lock().unwrap().push(v))).unwrap();
        assert_eq!(first["t"], "live");
        self.run = run
    }

    fn send(&mut self, what: &[u8], key: bool) {
        self.number += 1;
        let head = Head { key, number: self.number, ..Head::default() };
        self.room.picture(self.run, head, what.to_vec())
    }

    /// Sends pictures at the usual pace for a while.
    fn film(&mut self, what: &[u8], ms: u64) {
        let end = Instant::now() + Duration::from_millis(ms);
        while Instant::now() < end {
            self.send(what, true);
            std::thread::sleep(Duration::from_millis(33))
        }
    }

    /// Films until the scene is this one, because a busy computer draws slowly. Then a little longer: it has to stay.
    fn becomes(&mut self, what: &[u8], scene: &str, why: &str) {
        let end = Instant::now() + Duration::from_secs(8);
        while self.scene() != scene && Instant::now() < end {
            self.film(what, 66)
        }
        self.film(what, 200);
        assert_eq!(self.scene(), scene, "{why}")
    }

    fn look(&self, names: &[&str]) {
        let all = names.iter().map(|n| Watcher { name: n.to_string(), size: (1280, 720) });
        *self.stage.looking.lock().unwrap() = all.collect();
        self.stage.bell.notify_all()
    }

    fn shown(&self) -> u32 {
        self.stage.shown.lock().unwrap().0
    }

    fn told(&self, t: &str) -> Vec<Value> {
        self.phone.lock().unwrap().iter().filter(|v| v["t"] == t).cloned().collect()
    }

    fn scene(&self) -> String {
        self.room.state()["scene"].as_str().unwrap().into()
    }

    fn ui(&self, v: Value) -> Value {
        self.room.ui(&v).unwrap()
    }
}

fn soon(what: &str, mut done: impl FnMut() -> bool) {
    let end = Instant::now() + Duration::from_secs(15);
    while !done() {
        assert!(Instant::now() < end, "never happened: {what}");
        std::thread::sleep(Duration::from_millis(15))
    }
}

#[test]
fn a_microphone_needs_somewhere_to_go() {
    let mut s = set();
    s.live();
    s.room.heard(s.run, &json!({"t": "mic", "on": true}));
    let mic = &s.room.state()["mic"];
    assert_eq!((&mic["on"], &mic["outlets"]), (&json!(false), &json!([])));
    assert!(mic["problem"].as_str().unwrap().contains("virtual cable"), "{mic}");
    soon("the phone hears why", || {
        s.told("now").iter().any(|v| v["mic"]["why"].is_string() && v["mic"]["on"] == false)
    });
}

#[test]
fn a_program_sees_the_phone_and_the_phone_rests_when_it_leaves() {
    let mut s = set();
    s.look(&["Meetings"]);
    soon("the phone hears who wants it", || s.phones.lock().unwrap().iter().any(|v| v["want"] == "Meetings"));
    soon("an away card", || s.shown() > 0);
    assert_eq!(s.scene(), "away");
    s.live();
    soon("the phone hears it's settled", || s.phones.lock().unwrap().last().unwrap()["want"].is_null());
    s.film(b"p", 900);
    assert_eq!(s.scene(), "face");
    let out = s.stage.shown.lock().unwrap().1.clone();
    assert_eq!((out.width, out.height, out.bytes.len()), (1920, 1080, 1920 * 1080 * 3 / 2));
    assert!(!s.told("got").is_empty(), "the phone hears which pictures are through");
    s.look(&[]);
    let mut rested = false;
    for _ in 0..60 {
        s.film(b"p", 100);
        rested = s.told("rest").last().is_some_and(|v| v["on"] == true);
        if rested {
            break;
        }
    }
    assert!(rested, "the phone may rest once nobody looks");
    let before = s.shown();
    s.film(b"p", 300);
    assert_eq!(s.shown(), before, "nothing is drawn for nobody");
    s.look(&["Meetings"]);
    soon("the phone goes on", || s.told("rest").last().is_some_and(|v| v["on"] == false));
    s.room.end(s.run);
    soon("away again", || s.scene() == "away");
}

#[test]
fn nothing_is_drawn_or_asked_while_nobody_looks() {
    let s = set();
    std::thread::sleep(Duration::from_millis(500));
    assert_eq!(s.shown(), 0);
    assert!(s.phones.lock().unwrap().is_empty());
    // A program that only checks what the camera can do bothers nobody.
    s.look(&["Settings"]);
    std::thread::sleep(Duration::from_millis(300));
    s.look(&[]);
    std::thread::sleep(Duration::from_millis(1200));
    assert!(s.phones.lock().unwrap().iter().all(|v| v["want"].is_null()));
}

#[test]
fn a_frozen_phone_becomes_the_away_card_and_comes_back() {
    let mut s = set();
    s.look(&["Meetings"]);
    s.live();
    s.film(b"p", 400);
    assert_eq!(s.scene(), "face");
    soon("away while the phone is stuck", || s.scene() == "away");
    let before = s.shown();
    std::thread::sleep(Duration::from_millis(500));
    assert!(s.shown() > before, "viewers still get pictures");
    s.film(b"p", 300);
    assert_eq!(s.scene(), "face");
}

#[test]
fn tilt_cover_and_buttons_change_the_scene() {
    let mut s = set();
    s.look(&["Meetings"]);
    s.live();
    s.film(b"p", 200);
    s.room.heard(s.run, &json!({"t": "tilt", "to": "desk"}));
    s.becomes(b"p", "desk", "tipped over");
    s.room.heard(s.run, &json!({"t": "tilt", "to": "face"}));
    s.becomes(b"d", "away", "a hand over the lens");
    s.becomes(b"p", "face", "the hand is gone");
    s.ui(json!({"do": "cam:scene", "to": "away"}));
    s.becomes(b"p", "away", "the button");
    s.room.heard(s.run, &json!({"t": "tilt", "to": "desk"}));
    s.film(b"p", 200);
    assert_eq!(s.scene(), "away", "picking the phone up doesn't end a break");
    s.room.heard(s.run, &json!({"t": "tilt", "to": "face"}));
    s.ui(json!({"do": "cam:set", "patch": {"tilt": false}}));
    s.ui(json!({"do": "cam:scene", "to": "face"}));
    s.room.heard(s.run, &json!({"t": "tilt", "to": "desk"}));
    s.becomes(b"p", "face", "tilting is switched off");
}

#[test]
fn a_broken_picture_asks_for_a_fresh_start() {
    let mut s = set();
    s.look(&["Meetings"]);
    s.live();
    s.send(b"p", false);
    soon("a call for a picture that stands for itself", || s.told("key").len() == 1);
    s.film(b"p", 100);
    s.send(b"x", false);
    soon("another call", || s.told("key").len() == 2);
    s.film(b"p", 200);
    assert_eq!(s.scene(), "face");
}

#[test]
fn a_second_phone_takes_over_and_the_first_is_told() {
    let mut s = set();
    s.live();
    let first = s.run;
    s.live();
    assert_eq!(s.told("stop").len(), 1);
    s.room.end(first);
    assert_eq!(s.room.state()["live"], "Test phone", "the old end doesn't end the new run");
    s.room.stop("Paused on the PC");
    assert_eq!(s.told("stop")[1]["why"], "Paused on the PC");
    assert!(s.room.state()["live"].is_null());
}

#[test]
fn the_window_gets_its_pictures_with_and_without_a_phone() {
    let s = set();
    let file = |path: &str| s.room.file(path).unwrap().0;
    let number = |bytes: &[u8], at: usize| u16::from_le_bytes([bytes[at], bytes[at + 1]]) as usize;
    assert!(file("/cam.raw").is_empty(), "nothing yet, but now it's wanted");
    let mut newest = vec![];
    let mut newer = |path: &str| {
        newest = file(path);
        newest.clone()
    };
    soon("a preview of the drawn person", || newer("/cam.raw").len() == 6 + 960 * 540 * 3 / 2);
    soon("a sheet of looks, all of them drawn", || {
        let next = newer("/looks/aurora,noir!,made-stars,natural,film");
        next.get(4) == Some(&5) && next[6..11] == [1; 5]
    });
    assert_eq!((number(&newest, 0), number(&newest, 2)), (1280, 360), "four abreast");
    assert_eq!(newest.len(), 11 + 1280 * 360 * 3 / 2);
    assert!(file("/looks/noir,nonsense").is_empty(), "other looks have to be drawn first");
    let mut newest = vec![];
    soon("only what there is", || {
        newest = file("/looks/noir,nonsense");
        !newest.is_empty()
    });
    assert_eq!(newest[6..8], [1, 0]);
    for bad in ["/own/../studio.json", "/own/studio.json", "/etc/passwd"] {
        assert!(s.room.file(bad).is_none(), "{bad}");
    }
    assert_eq!(s.shown(), 0, "no program looked");
}

#[test]
fn looks_words_and_pictures_from_the_window() {
    let s = set();
    s.ui(json!({"do": "cam:look", "id": "noir"}));
    s.ui(json!({"do": "cam:set", "patch": {"studio": {"look": {"grain": 0.9}}}}));
    let id = s.ui(json!({"do": "cam:save", "name": "Mine"}));
    let state = s.room.state();
    assert_eq!((&state["book"]["studio"]["from"], &state["looks"][16]["id"]), (&id, &id));
    let folder = s.room.state();
    drop(folder);
    let file = tempfile::tempdir().unwrap();
    let wall = file.path().join("wall.png");
    image::RgbImage::from_pixel(400, 300, image::Rgb([200, 10, 10])).save(&wall).unwrap();
    let name = s.ui(json!({"do": "cam:picture", "path": wall}));
    assert_eq!(s.room.state()["book"]["studio"]["look"]["backdrop"], "picture");
    assert!(s.room.file(&format!("/own/{}", name.as_str().unwrap())).is_some());
    s.ui(json!({"do": "cam:drop_picture", "name": name}));
    assert!(s.room.state()["pictures"].as_array().unwrap().is_empty());
    let refused = |v: Value| s.room.ui(&v).is_err();
    assert!(refused(json!({"do": "cam:words", "name": "../../evil", "data": ""})));
    assert!(refused(json!({"do": "cam:words", "name": "tag", "data": "bm90IGEgcGljdHVyZQ=="})));
    assert!(refused(json!({"do": "cam:react", "kind": "money"})));
    assert!(refused(json!({"do": "cam:phone", "v": {"zoom": 2}})), "no phone is live");
    assert!(refused(json!({"do": "cam:set", "patch": {"studio": 5}})));
    assert!(Path::new(&wall).exists());
}
