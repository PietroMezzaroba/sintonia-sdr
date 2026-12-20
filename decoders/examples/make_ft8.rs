//! make_ft8 <out.cu8>: one 15 s turn of three FT8 signals at 1 MS/s, dial 100 kHz above the centre.
use mfsk_core::prelude::{encode, TxAudio};
fn main() {
    let mut z = vec![(0f64, 0f64); 12_000 * 17];
    for (text, hz, amp) in [("CQ IU3TST JO22", 900.0, 0.2f64), ("IU3TST DL1ABC -10", 1_500.0, 0.02), ("K1ABC IU3TST R-05", 2_200.0, 0.05)] {
        let a = encode(mfsk_core::prelude::Mode::Ft8, text).unwrap().synthesize(&TxAudio::new(12_000, hz));
        for (i, v) in a.iter().enumerate() { z[6_000 + i].0 += *v as f64 * amp; }
    }
    let mut seed = 1u32;
    let mut noise = || { seed = seed.wrapping_mul(1_664_525).wrapping_add(1_013_904_223); (seed >> 8) as f64 / 16_777_216.0 - 0.5 };
    let rate = 1_000_000f64;
    let mut out = Vec::new();
    for i in 0..(16.5 * rate) as usize {
        let t = i as f64 / rate;
        let p = t * 12_000.0;
        let (k, f) = (p as usize, p.fract());
        let a = z[k].0 + (z[k + 1].0 - z[k].0) * f;
        let w = std::f64::consts::TAU * 100_000.0 * t;
        out.push(((a * w.cos() + 0.3 * noise()) * 127.5 + 127.5).round().clamp(0.0, 255.0) as u8);
        out.push(((a * w.sin() + 0.3 * noise()) * 127.5 + 127.5).round().clamp(0.0, 255.0) as u8);
    }
    std::fs::write(std::env::args().nth(1).unwrap(), out).unwrap();
}
