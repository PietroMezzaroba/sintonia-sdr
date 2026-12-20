//! RDS from the FM composite signal. Written for this app: the decoder in `demod/rds.rs` does not
//! lock onto a clean test signal (tests-iq/make_signals.py).
//!
//! Works for both subcarrier phases the standard allows, because the carrier phase is measured
//! from the symbols. Blocks are only used as received without errors.

use num_complex::Complex64;
use serde_json::{json, Value};
use std::f64::consts::{PI, TAU};

const SYMBOL_RATE: f64 = 1187.5;
/// Parity check matrix and the syndromes of the block offsets A, B, C, D and C' (IEC 62106).
const PARITY: [u16; 26] = [
    0x200, 0x100, 0x080, 0x040, 0x020, 0x010, 0x008, 0x004, 0x002, 0x001, 0x2DC, 0x16E, 0x0B7, 0x287, 0x39F, 0x313,
    0x355, 0x376, 0x1BB, 0x201, 0x3DC, 0x1EE, 0x0F7, 0x2A7, 0x38F, 0x31B,
];
const SYNDROMES: [u16; 4] = [0x3D8, 0x3D4, 0x25C, 0x258];
const SYNDROME_C2: u16 = 0x3CC;

pub struct Rds {
    nco: f64,
    step: f64,
    factor: usize,
    sum: Complex64,
    summed: usize,
    /// The last symbol's decimated samples.
    ring: Vec<Complex64>,
    at: usize,
    timing: f64,
    per_symbol: f64,
    /// Mean matched filter output for every position within a symbol; the symbols are at the peak.
    energy: Vec<f64>,
    taken: bool,
    squared: Complex64,
    phase: f64,
    last: bool,
    blocks: Blocks,
    info: Info,
}

impl Rds {
    pub fn new(rate: f64) -> Self {
        let factor = (rate / 24_000.0).round().max(1.0) as usize;
        let per_symbol = rate / factor as f64 / SYMBOL_RATE;
        let n = per_symbol.round() as usize;
        Self {
            nco: 0.0,
            step: TAU * 57_000.0 / rate,
            factor,
            sum: Complex64::default(),
            summed: 0,
            ring: vec![Complex64::default(); n],
            at: 0,
            timing: 0.0,
            per_symbol,
            energy: vec![0.0; n],
            taken: false,
            squared: Complex64::default(),
            phase: 0.0,
            last: false,
            blocks: Blocks::default(),
            info: Info::default(),
        }
    }

    /// The station as known so far, whenever something new was received.
    pub fn process(&mut self, composite: &[f32]) -> Option<Value> {
        let mut news = None;
        for &x in composite {
            self.sum += Complex64::from_polar(x as f64, -self.nco);
            self.nco = (self.nco + self.step) % TAU;
            self.summed += 1;
            if self.summed == self.factor {
                let z = self.sum / self.factor as f64;
                (self.sum, self.summed) = (Complex64::default(), 0);
                if let Some(bit) = self.decimated(z) {
                    if let Some(group) = self.blocks.push(bit) {
                        news = self.info.group(group).or(news);
                    }
                }
            }
        }
        news
    }

    fn decimated(&mut self, z: Complex64) -> Option<bool> {
        let n = self.ring.len();
        self.ring[self.at] = z;
        self.at = (self.at + 1) % n;
        // A symbol is one half with one sign and one with the other
        let half = n / 2;
        let mut v = Complex64::default();
        for k in 0..half {
            v += self.ring[(self.at + k) % n] - self.ring[(self.at + n - 1 - k) % n];
        }
        let bin = (self.timing as usize).min(n - 1);
        self.energy[bin] += 0.01 * (v.norm() - self.energy[bin]);
        self.timing += 1.0;
        if self.timing >= self.per_symbol {
            self.timing -= self.per_symbol;
            self.taken = false;
        }
        let peak = (0..n).max_by(|&a, &b| self.energy[a].total_cmp(&self.energy[b])).unwrap_or(0);
        if bin < peak || self.taken {
            return None;
        }
        self.taken = true;
        // Two-phase modulation: squaring removes the data and leaves twice the carrier phase
        self.squared = self.squared * 0.98 + v * v;
        let half_angle = self.squared.arg() / 2.0;
        self.phase = half_angle + ((self.phase - half_angle) / PI).round() * PI;
        let now = (v * Complex64::from_polar(1.0, -self.phase)).re > 0.0;
        let bit = now != self.last;
        self.last = now;
        Some(bit)
    }
}

/// Finds the 26 bit blocks and puts groups of four together.
#[derive(Default)]
struct Blocks {
    register: u32,
    count: usize,
    /// Position and bit count of the last valid block while searching.
    candidate: Option<(usize, usize)>,
    synced: bool,
    index: usize,
    errors: u32,
    group: [Option<u16>; 4],
}

impl Blocks {
    fn offset(&self) -> Option<usize> {
        let s = (0..26).filter(|i| self.register >> (25 - i) & 1 == 1).fold(0, |s, i| s ^ PARITY[i]);
        if s == SYNDROME_C2 { Some(2) } else { SYNDROMES.iter().position(|x| *x == s) }
    }

    fn push(&mut self, bit: bool) -> Option<[Option<u16>; 4]> {
        self.register = (self.register << 1 | bit as u32) & 0x3FF_FFFF;
        self.count += 1;
        let data = (self.register >> 10) as u16;
        if !self.synced {
            let found = self.offset()?;
            if let Some((index, count)) = self.candidate {
                let passed = self.count - count;
                // Two blocks in the right order at the right distance: chance is out of the question
                if passed % 26 == 0 && passed <= 104 && (index + passed / 26) % 4 == found {
                    (self.synced, self.errors, self.group) = (true, 0, [None; 4]);
                    self.index = found;
                    self.count = 0;
                    self.candidate = None;
                    return self.store(Some(data));
                }
            }
            self.candidate = Some((found, self.count));
            return None;
        }
        if self.count < 26 {
            return None;
        }
        self.count = 0;
        self.index = (self.index + 1) % 4;
        let valid = self.offset() == Some(self.index);
        self.errors = if valid { self.errors.saturating_sub(1) } else { self.errors + 2 };
        if self.errors > 24 {
            *self = Self::default();
            return None;
        }
        self.store(valid.then_some(data))
    }

    fn store(&mut self, data: Option<u16>) -> Option<[Option<u16>; 4]> {
        self.group[self.index] = data;
        (self.index == 3).then(|| std::mem::replace(&mut self.group, [None; 4]))
    }
}

#[derive(Default)]
struct Info {
    pi: u16,
    pty: u8,
    name: [Option<[u8; 2]>; 4],
    shown_name: String,
    text: [Option<[u8; 4]>; 16],
    text_flag: bool,
    shown_text: String,
    sent: Option<Value>,
}

fn string(bytes: impl Iterator<Item = u8>) -> String {
    // The letters of the RDS character set that Italian needs; others outside ASCII are left out
    let accented = ['á', 'à', 'é', 'è', 'í', 'ì', 'ó', 'ò', 'ú', 'ù'];
    let s: String = bytes
        .filter_map(|b| match b {
            0x20..=0x7E => Some(b as char),
            0x80..=0x89 => Some(accented[b as usize - 0x80]),
            _ => Some(' '),
        })
        .collect();
    s.split_whitespace().collect::<Vec<_>>().join(" ")
}

impl Info {
    fn group(&mut self, g: [Option<u16>; 4]) -> Option<Value> {
        if let Some(pi) = g[0] {
            if pi != self.pi {
                *self = Info { pi, ..Info::default() };
            }
        }
        let b = g[1]?;
        if self.pi == 0 {
            return None;
        }
        self.pty = (b >> 5 & 31) as u8;
        match b >> 11 {
            0 | 1 => {
                let at = (b & 3) as usize;
                if let Some(d) = g[3] {
                    self.name[at] = Some(d.to_be_bytes());
                }
                // Shown once complete, so that a name never mixes two stations or two texts
                if at == 3 && self.name.iter().all(Option::is_some) {
                    self.shown_name = string(self.name.iter().flatten().flatten().copied());
                    self.name = [None; 4];
                }
            }
            4 => {
                let flag = b & 16 != 0;
                if flag != self.text_flag {
                    (self.text_flag, self.text) = (flag, [None; 16]);
                }
                if let (Some(c), Some(d)) = (g[2], g[3]) {
                    let (c, d) = (c.to_be_bytes(), d.to_be_bytes());
                    self.text[(b & 15) as usize] = Some([c[0], c[1], d[0], d[1]]);
                }
                let got: Vec<u8> = self.text.iter().map_while(|x| *x).flatten().collect();
                let end = got.iter().position(|x| *x == 13).or((got.len() == 64).then_some(64));
                if let Some(end) = end {
                    self.shown_text = string(got[..end].iter().copied());
                }
            }
            _ => {}
        }
        let now = json!({"pi": self.pi, "pty": self.pty, "name": self.shown_name, "text": self.shown_text});
        if self.sent.as_ref() == Some(&now) {
            return None;
        }
        self.sent = Some(now.clone());
        Some(now)
    }
}
