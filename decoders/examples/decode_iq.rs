//! decode_iq <file.cu8> <rate> <center Hz> <mode> <frequency Hz> [start unix s|live|-] [settings]: prints the events of a recording.
use sintonia_decoders::engine::{Pipeline, Samples};
fn main() {
    let a: Vec<String> = std::env::args().skip(1).collect();
    let (rate, center, freq): (u32, f64, i64) = (a[1].parse().unwrap(), a[2].parse().unwrap(), a[4].parse().unwrap());
    let start: i64 = a.get(5).and_then(|s| s.parse().ok()).unwrap_or(1_766_000_000);
    let data = std::fs::read(&a[0]).unwrap();
    let mut p = Pipeline::new(&a[3], freq, 0, a.get(6).map(String::as_str).unwrap_or("{}"));
    let live = a.get(5).is_some_and(|s| s == "live");
    let began = std::time::Instant::now();
    let mut sent = 0u64;
    for chunk in data.chunks(65_536) {
        sent += chunk.len() as u64 / 2;
        if live {
            let due = std::time::Duration::from_secs_f64(sent as f64 / rate as f64);
            std::thread::sleep(due.saturating_sub(began.elapsed()));
        }
        let now = start * 1_000_000_000 + (sent as f64 / rate as f64 * 1e9) as i64;
        for e in p.feed(&Samples { center_hz: center, rate, iq: chunk.to_vec() }, now) {
            if e["k"] != "status" { println!("{e}"); }
        }
    }
    std::thread::sleep(std::time::Duration::from_millis(1500)); // the slot decoders answer from their own thread
    for e in p.feed(&Samples { center_hz: center, rate, iq: vec![127; 4096] }, start * 1_000_000_000 + (sent as f64 / rate as f64 * 1e9) as i64) {
        if e["k"] != "status" { println!("{e}"); }
    }
    let secs = sent as f64 / rate as f64;
    eprintln!("{secs:.1} s of signal in {:.2} s", began.elapsed().as_secs_f64() - 1.5);
}
