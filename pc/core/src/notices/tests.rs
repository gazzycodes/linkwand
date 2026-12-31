use super::*;

fn n(id: &str, text: &str, fresh: bool) -> Value {
    json!({
        "id": id,
        "app": "a.b",
        "name": "Chat",
        "title": "Somebody",
        "text": text,
        "ago": 0,
        "clear": true,
        "fresh": fresh
    })
}

#[test]
fn news_interrupts_once() {
    let l = Notices::default();
    let (a, w) = l.take("p", &n("1", "hello", true)).unwrap();
    assert!(w);
    assert_eq!(l.take("p", &n("1", "hello", true)), Some((a, false)), "the same again is no news");
    assert_eq!(l.take("p", &n("1", "more", true)), Some((a, true)));
    assert_eq!(l.take("p", &n("1", "quiet change", false)), Some((a, false)));
    assert_eq!(l.count(), json!({"new": 1, "all": 1}));
    assert!(l.take("p", &json!({"text": "no id"})).is_none());
    assert_ne!(l.take("q", &n("1", "hello", true)).unwrap().0, a, "two phones don't mix");
    assert_eq!(l.keep("p", |o| o.key != "1"), vec![a]);
    assert_eq!(l.count()["all"], 1);
}

#[test]
fn stays_small() {
    let l = Notices::default();
    for i in 0..500 {
        l.take("p", &n(&i.to_string(), &"x".repeat(100_000), true));
    }
    assert_eq!(l.count()["all"], MOST);
    l.all(|l| assert!(l["p"].iter().all(|o| o.v["text"].as_str().unwrap().len() <= 4000)));
    let t = tidy(&json!({
        "title": 5,
        "lines": "no",
        "acts": [1, {"k": "a0", "n": "Do\u{7}ne"}],
        "reply": [],
        "other": "gone"
    }));
    assert_eq!(t["title"], "");
    assert_eq!(t["acts"][1]["n"], "Done");
    assert!(t.get("other").is_none() && t["reply"].is_null());
}
