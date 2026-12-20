//! Gives the results of all decoders one simple shape for the screen:
//! `msg` (a line with title and text), `item` (a ship or sensor, updated in place), `text`
//! (continuous text), `img`/`row`/`img_end` (pictures), `status` and `warn`.

use std::collections::HashMap;

use serde_json::{json, Value};

pub struct Presenter {
    mode: String,
    seen: HashMap<String, String>,
    warning: String,
}

fn s<'a>(v: &'a Value, key: &str) -> &'a str {
    v.get(key).and_then(Value::as_str).unwrap_or("").trim()
}
fn f(v: &Value, key: &str) -> Option<f64> {
    v.get(key).and_then(Value::as_f64)
}
fn join(parts: &[String]) -> String {
    parts.iter().filter(|p| !p.is_empty()).cloned().collect::<Vec<_>>().join(" · ")
}

impl Presenter {
    pub fn new(mode: &str) -> Self {
        Self { mode: mode.into(), seen: HashMap::new(), warning: String::new() }
    }

    /// True the first time `key` appears with this `content`.
    fn changed(&mut self, key: String, content: String) -> bool {
        if self.seen.len() > 5_000 {
            self.seen.clear();
        }
        self.seen.insert(key, content.clone()).as_ref() != Some(&content)
    }

    fn msg(title: &str, text: &str, at: i64, v: &Value, pos: &Value) -> Value {
        let mut m = json!({"k": "msg", "title": title, "text": text, "at": at});
        if let Some(snr) = f(v, "snrDb").or(f(v, "snr_db")).filter(|x| *x != 0.0) {
            m["snr"] = json!(snr);
        }
        if let Some(hz) = f(v, "rfHz").or(f(v, "freqHz")).or(f(v, "freq_hz")) {
            m["hz"] = json!(hz);
        }
        if let (Some(lat), Some(lon)) = (f(pos, "lat"), f(pos, "lon")) {
            m["lat"] = json!(lat);
            m["lon"] = json!(lon);
        }
        m
    }

    pub fn present(&mut self, v: &Value, now: i64, out: &mut Vec<Value>) {
        // Some decoders say with every result whether the receiver covers their channels
        let code = if !s(v, "unavailable").is_empty() { "outside" } else if !s(v, "degraded").is_empty() { "partial" } else { "" };
        if (v.get("unavailable").is_some() || v.get("degraded").is_some()) && code != self.warning {
            self.warning = code.into();
            out.push(json!({"k": "warn", "code": code, "text": join(&[s(v, "unavailable").into(), s(v, "degraded").into()])}));
        }
        if self.mode == "rds" {
            return self.rds(v, now, out);
        }
        for list in ["vessels", "messages", "log", "devices", "aircraft"] {
            if let Some(items) = v.get(list).and_then(Value::as_array) {
                for i in items {
                    self.listed(list, i, now, out);
                }
                if let Some(n) = f(v, "bursts") {
                    out.push(json!({"k": "status", "count": n}));
                }
                return;
            }
        }
        match s(v, "kind") {
            "text" => out.push(json!({"k": "text", "text": v["text"]})),
            "start" => out.push(json!({"k": "img", "id": v["imageId"], "w": v["width"], "h": v["height"], "title": s(v, "sstvMode"), "at": now})),
            "line" => out.push(json!({"k": "row", "id": v["imageId"], "w": v["width"], "y": v["y"], "rgb": v.get("rgb"), "gray": v.get("gray")})),
            "complete" => out.push(json!({"k": "img_end", "id": v["imageId"]})),
            "unsupported" => out.push(json!({"k": "warn", "code": "unsupported", "text": format!("SSTV mode not supported: {}", s(v, "name"))})),
            "status" => {
                let count = ["decodes", "frames"].iter().find_map(|k| f(v, k));
                out.push(json!({"k": "status", "count": count, "level": f(v, "level").or(f(v, "signal"))}));
            }
            "slot" => out.push(json!({"k": "slot", "count": v["decodes"], "ms": v["elapsedMs"]})),
            _ if !s(v, "text").is_empty() => out.push(self.single(v, now)),
            _ => {}
        }
    }

    fn single(&self, v: &Value, now: i64) -> Value {
        let (mode, text) = (self.mode.as_str(), s(v, "text"));
        match mode {
            "acars" => {
                let a = &v["acars"];
                let title = join(&[s(a, "flight").into(), s(a, "address").trim_start_matches('.').into()]);
                let label = s(a, "label");
                let body = if text.is_empty() { String::new() } else { text.to_string() };
                Self::msg(&title, &join(&[if label.is_empty() { String::new() } else { format!("[{label}]") }, body]), now, v, v)
            }
            "aprs" => {
                let a = &v["aprs"];
                let from = s(a, "from");
                let body = text.strip_prefix(from).unwrap_or(text).trim();
                Self::msg(from, body, now, v, a)
            }
            "navtex" => {
                let n = &v["navtex"];
                let body = if s(n, "text").is_empty() { text } else { s(n, "text") };
                Self::msg(text.get(..text.find("  ").unwrap_or(text.len())).unwrap_or(text), body, now, v, v)
            }
            "js8" => Self::msg(s(v, "callsign"), text, now, v, v),
            "ft8" | "ft4" | "ft2" | "fst4" | "q65" | "jt65" | "jt9" | "wspr" | "msk144" => {
                // "CQ IU3ABC JO22" / "IU3ABC DL1XYZ -10": the sender is the first call after CQ, else the second
                let words: Vec<&str> = text.split_whitespace().collect();
                let call = |w: &&&str| w.len() >= 3 && w.chars().any(|c| c.is_ascii_digit()) && w.chars().any(|c| c.is_ascii_alphabetic());
                let sender = match words.first() {
                    Some(&"CQ") | None => words.iter().skip(1).find(call),
                    _ if mode == "wspr" => words.first(),
                    _ => words.get(1),
                };
                let mut m = Self::msg(sender.copied().unwrap_or(""), text, now, v, v);
                if !s(v, "grid").is_empty() {
                    m["grid"] = v["grid"].clone();
                }
                m
            }
            _ => Self::msg("", text, now, v, v),
        }
    }

    fn listed(&mut self, list: &str, i: &Value, now: i64, out: &mut Vec<Value>) {
        let item = |id: String, title: String, text: String, v: &Value| {
            let mut m = Self::msg(&title, &text, now, v, v);
            m["k"] = json!("item");
            m["id"] = json!(id);
            m
        };
        match list {
            "vessels" => {
                let mmsi = i.get("mmsi").and_then(Value::as_u64).unwrap_or(0).to_string();
                let name = s(i, "name");
                let speed = f(i, "sog_kt").or(f(i, "speed_kt")).or(f(i, "sog")).map(|x| format!("{x:.1} kt")).unwrap_or_default();
                let course = f(i, "cog_deg").or(f(i, "course_deg")).or(f(i, "cog")).map(|x| format!("{x:.0}°")).unwrap_or_default();
                let dest = s(i, "destination");
                let kind = i.get("ship_type").and_then(Value::as_u64).and_then(ship_type).unwrap_or("");
                let text = join(&[
                    if name.is_empty() { String::new() } else { format!("MMSI {mmsi}") },
                    kind.into(), speed, course,
                    if dest.is_empty() { String::new() } else { format!("→ {dest}") },
                ]);
                let title = if name.is_empty() { format!("MMSI {mmsi}") } else { name.to_string() };
                let pos = format!("{:?}{:?}", f(i, "lat"), f(i, "lon"));
                if self.changed(format!("ais{mmsi}"), format!("{title}{text}{pos}")) {
                    out.push(item(mmsi, title, text, i));
                }
            }
            "messages" => {
                let at = i.get("at").and_then(Value::as_i64).unwrap_or(now);
                if self.changed(format!("{at}{}", s(i, "rawHex")), String::new()) {
                    out.push(Self::msg(&join(&[s(i, "srcHex").into(), s(i, "frameLabel").into()]), s(i, "summary"), at, i, i));
                }
            }
            "log" => {
                let at = i.get("unix").and_then(Value::as_i64).unwrap_or(now);
                if self.changed(format!("{at}{}{}", s(i, "kind"), s(i, "details")), String::new()) {
                    let p = &i["position"];
                    let title = join(&[s(p, "flight").into(), s(i, "kind").into()]);
                    let mut m = Self::msg(&title, s(i, "details"), at, i, p);
                    if let Some(khz) = f(i, "freqKhz") {
                        m["hz"] = json!(khz * 1000.0);
                    }
                    out.push(m);
                }
            }
            "devices" => {
                let id = i["id"].to_string();
                let count = i.get("count").and_then(Value::as_u64).unwrap_or(0);
                let title = [s(i, "model"), s(i, "protocol")].into_iter().find(|x| !x.is_empty()).unwrap_or("?").to_string();
                let text = join(&[s(i, "device").into(), s(i, "readingsText").into(), format!("{count}×")]);
                if self.changed(format!("ism{id}"), format!("{count}{text}")) {
                    out.push(item(id, title, text, i));
                }
            }
            _ => {}
        }
    }

    fn rds(&mut self, v: &Value, now: i64, out: &mut Vec<Value>) {
        let (name, text) = (s(v, "name"), s(v, "text"));
        let kind = v["pty"].as_u64().and_then(|p| PROGRAMME_TYPES.get(p as usize)).copied().unwrap_or("");
        let code = format!("PI {:04X}", v["pi"].as_u64().unwrap_or(0));
        let title = if name.is_empty() { code.clone() } else { name.to_string() };
        out.push(json!({"k": "item", "id": "rds", "title": title, "text": join(&[kind.into(), code]), "at": now}));
        if !text.is_empty() && self.changed("text".into(), text.into()) {
            out.push(json!({"k": "msg", "title": name, "text": text, "at": now}));
        }
    }
}

const PROGRAMME_TYPES: [&str; 32] = [
    "", "Notiziario", "Attualità", "Informazione", "Sport", "Istruzione", "Teatro", "Cultura", "Scienza", "Varie",
    "Musica pop", "Musica rock", "Musica leggera", "Classica leggera", "Classica", "Altra musica", "Meteo", "Economia",
    "Per bambini", "Società", "Religione", "Telefonate", "Viaggi", "Tempo libero", "Jazz", "Country",
    "Musica nazionale", "Anni passati", "Folk", "Documentari", "Prova allarme", "Allarme",
];

/// AIS ship type (first digit, with the special cases of the 3x and 5x groups).
fn ship_type(code: u64) -> Option<&'static str> {
    Some(match code {
        30 => "peschereccio",
        31 | 32 | 52 => "rimorchiatore",
        33 => "draga",
        35 => "militare",
        36 => "barca a vela",
        37 => "diporto",
        40..=49 => "veloce",
        50 => "pilota",
        51 => "soccorso",
        55 => "polizia",
        60..=69 => "passeggeri",
        70..=79 => "cargo",
        80..=89 => "petroliera",
        _ => return None,
    })
}
