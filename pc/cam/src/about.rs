//! What the phone says about its camera, kept to what is known here: numbers are numbers, switches are switches, and
//! names are short. Everything else is left out, so whatever shows it can rely on that.
use serde_json::{json, Map, Value};

const NUMBERS: [&str; 6] = ["zoom", "least", "most", "w", "h", "delay"];
const SWITCHES: [&str; 6] = ["front", "can_torch", "torch", "locked", "focuses", "hot"];
/// More lenses than any phone has.
const LENSES: usize = 12;
const LONGEST: usize = 40;

pub fn checked(told: &Value) -> Value {
    let mut about = Map::new();
    let mut keep = |k: &str, fine: bool| {
        if fine {
            about.insert(k.into(), told[k].clone());
        }
    };
    for k in NUMBERS {
        keep(k, told[k].is_number())
    }
    for k in SWITCHES {
        keep(k, told[k].is_boolean())
    }
    if let Some(id) = word(&told["lens"]) {
        about.insert("lens".into(), json!(id));
    }
    let lens = |l: &Value| Some(json!({"id": word(&l["id"])?, "name": word(&l["name"])?}));
    let lenses: Vec<Value> = told["lenses"].as_array().into_iter().flatten().filter_map(lens).take(LENSES).collect();
    about.insert("lenses".into(), json!(lenses));
    Value::Object(about)
}

/// Letters, digits and the little that stands between them.
fn word(v: &Value) -> Option<String> {
    let fine = |c: &char| c.is_alphanumeric() || " .,-_:()+/".contains(*c);
    v.as_str().map(|s| s.chars().filter(fine).take(LONGEST).collect())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn what_a_phone_says_comes_through() {
        let told = json!({
            "lens": "1",
            "front": true,
            "lenses": [{"id": "0", "name": "Back"}, {"id": "1", "name": "Front, wide"}],
            "zoom": 1.5,
            "least": 0.6,
            "most": 8,
            "can_torch": false,
            "torch": false,
            "locked": true,
            "focuses": false,
            "w": 1920,
            "h": 1080,
            "delay": 42,
            "hot": false
        });
        assert_eq!(checked(&told), told);
    }

    #[test]
    fn anything_else_is_left_out() {
        let about = checked(&json!({
            "t": "about",
            "lens": 7,
            "front": "yes",
            "zoom": "2\"><b>",
            "delay": {"a": 1},
            "torch": 1,
            "lenses": [{"id": "0", "name": "<i>Back</i>\""}, "x", {"id": 3}],
            "more": "words"
        }));
        assert_eq!(about, json!({"lenses": [{"id": "0", "name": "iBack/i"}]}));
        assert_eq!(checked(&json!({"lenses": "none"})), json!({"lenses": []}));
    }
}
