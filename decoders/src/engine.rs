//! Runs one decoder on its own thread, fed with the raw samples of the receiver.

use std::collections::VecDeque;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::mpsc::{sync_channel, Receiver, SyncSender, TrySendError};
use std::sync::Arc;
use std::thread::JoinHandle;

use num_complex::Complex32;
use parking_lot::Mutex;
use serde_json::{json, Value};

use crate::config::DecoderConfig;
use crate::decoders::{build_channel, now_ns, Channel};
use crate::demod::fm::FmStereoDemod;
use crate::demod::Demodulator;
use crate::dsp::{IqExtractor, IqExtractorConfig};
use crate::present::Presenter;
use crate::rds::Rds;

/// About a second of samples may wait; beyond that they are dropped, never the radio delayed.
const MAX_QUEUED_SECONDS: f64 = 1.0;
const MAX_EVENTS: usize = 2_000;

pub struct Samples {
    pub center_hz: f64,
    pub rate: u32,
    pub iq: Vec<u8>,
}

/// Station name and text of an FM broadcast.
struct RdsChannel {
    extractor: IqExtractor,
    demod: FmStereoDemod,
    rds: Rds,
    pcm: Vec<i16>,
    complex: Vec<Complex32>,
}

impl RdsChannel {
    fn new(frequency_hz: i64, center_hz: f64, rate: u32) -> Result<Self, String> {
        let offset = frequency_hz - center_hz as i64;
        if offset.unsigned_abs() + 100_000 > rate as u64 / 2 {
            return Err("frequency outside the received span".into());
        }
        let extractor = IqExtractor::new(IqExtractorConfig {
            input_sample_rate: rate as i32,
            output_sample_rate: 240_000,
            tune_offset: offset as i32,
            dc_offset_removal: true,
        })
        .map_err(|e| e.to_string())?;
        let actual = extractor.output_sample_rate() as f64;
        let mut demod = FmStereoDemod::new(50e-6);
        demod.init(actual).map_err(|e| e.to_string())?;
        Ok(Self { extractor, demod, rds: Rds::new(actual), pcm: Vec::new(), complex: Vec::new() })
    }

    fn process(&mut self, iq: &[u8]) -> Option<Value> {
        self.extractor.process_into(iq, &mut self.pcm);
        self.complex.clear();
        self.complex.extend(self.pcm.chunks_exact(2).map(|p| Complex32::new(p[0] as f32 / 32768.0, p[1] as f32 / 32768.0)));
        if self.complex.is_empty() {
            return None;
        }
        self.demod.process(&self.complex);
        self.rds.process(self.demod.composite())
    }
}

enum Decoder {
    Channel(Box<Channel>),
    Rds(Box<RdsChannel>),
}

impl Decoder {
    fn new(cfg: &DecoderConfig, center_hz: f64, rate: u32) -> Result<Self, String> {
        if cfg.mode == "rds" {
            return RdsChannel::new(cfg.frequency_hz, center_hz, rate).map(|c| Decoder::Rds(Box::new(c)));
        }
        build_channel(cfg, center_hz, rate).map(|c| Decoder::Channel(Box::new(c)))
    }

    fn process(&mut self, iq: &[u8], now: i64) -> Vec<Value> {
        match self {
            Decoder::Channel(c) => {
                c.process_chunk(iq, now);
                c.take_results()
            }
            Decoder::Rds(c) => c.process(iq).into_iter().collect(),
        }
    }
}

/// Turns samples into events for the screen. Separate from [`Engine`], so that tests can give it
/// the time of a recording.
pub struct Pipeline {
    cfg: DecoderConfig,
    decoder: Option<Decoder>,
    tuned: (f64, u32),
    presenter: Presenter,
}

impl Pipeline {
    pub fn new(mode: &str, frequency_hz: i64, bandwidth_hz: i32, settings: &str) -> Self {
        let cfg = DecoderConfig {
            id: mode.into(),
            enabled: true,
            dongle_id: "usb".into(),
            mode: mode.into(),
            frequency_hz,
            bandwidth_hz,
            retention_days: 0,
            settings: serde_json::from_str(settings).unwrap_or_default(),
        };
        Self { presenter: Presenter::new(mode), cfg, decoder: None, tuned: (f64::NAN, 0) }
    }

    pub fn feed(&mut self, s: &Samples, now: i64) -> Vec<Value> {
        let mut out = Vec::new();
        if self.tuned != (s.center_hz, s.rate) {
            self.tuned = (s.center_hz, s.rate);
            self.decoder = match Decoder::new(&self.cfg, s.center_hz, s.rate) {
                Ok(d) => {
                    out.push(json!({"k": "ready"}));
                    Some(d)
                }
                Err(e) => {
                    let code = if e.contains("outside") { "outside" } else { "failed" };
                    out.push(json!({"k": "error", "code": code, "text": e}));
                    None
                }
            };
        }
        if let Some(d) = &mut self.decoder {
            for raw in d.process(&s.iq, now) {
                self.presenter.present(&raw, now / 1_000_000_000, &mut out);
            }
        }
        out
    }
}

pub struct Engine {
    tx: Option<SyncSender<Samples>>,
    join: Option<JoinHandle<()>>,
    events: Arc<Mutex<VecDeque<Value>>>,
    queued: Arc<AtomicU64>,
    dropped: AtomicU64,
}

impl Engine {
    pub fn start(mode: &str, frequency_hz: i64, bandwidth_hz: i32, settings: &str) -> std::io::Result<Self> {
        let (tx, rx): (_, Receiver<Samples>) = sync_channel(512);
        let events = Arc::new(Mutex::new(VecDeque::new()));
        let queued = Arc::new(AtomicU64::new(0));
        let mut pipeline = Pipeline::new(mode, frequency_hz, bandwidth_hz, settings);
        let (out, waiting) = (events.clone(), queued.clone());
        let join = std::thread::Builder::new().name(format!("decoder-{mode}")).spawn(move || {
            while let Ok(s) = rx.recv() {
                // A decoder bug must end this decoder with a message, not the whole app
                let r = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| pipeline.feed(&s, now_ns())));
                waiting.fetch_sub(s.iq.len() as u64, Ordering::Relaxed);
                let failed = r.is_err();
                let new = r.unwrap_or_else(|_| vec![json!({"k": "error", "code": "failed", "text": "decoder stopped by an internal error"})]);
                let mut q = out.lock();
                q.extend(new);
                while q.len() > MAX_EVENTS {
                    q.pop_front();
                }
                if failed {
                    break;
                }
            }
        })?;
        Ok(Self { tx: Some(tx), join: Some(join), events, queued, dropped: AtomicU64::new(0) })
    }

    /// Never blocks. Returns false if the samples were dropped.
    pub fn push(&self, s: Samples) -> bool {
        let len = s.iq.len() as u64;
        let limit = (s.rate as f64 * 2.0 * MAX_QUEUED_SECONDS) as u64;
        let sent = self.queued.load(Ordering::Relaxed) + len <= limit.max(len) && {
            self.queued.fetch_add(len, Ordering::Relaxed);
            match self.tx.as_ref().map(|tx| tx.try_send(s)) {
                Some(Ok(())) => true,
                Some(Err(TrySendError::Full(_) | TrySendError::Disconnected(_))) | None => {
                    self.queued.fetch_sub(len, Ordering::Relaxed);
                    false
                }
            }
        };
        if !sent {
            self.dropped.fetch_add(len / 2, Ordering::Relaxed);
        }
        sent
    }

    /// The events since the last call, as a JSON array.
    pub fn poll(&self) -> String {
        let events: Vec<Value> = self.events.lock().drain(..).collect();
        Value::Array(events).to_string()
    }

    pub fn dropped(&self) -> u64 {
        self.dropped.load(Ordering::Relaxed)
    }
}

impl Drop for Engine {
    fn drop(&mut self) {
        self.tx = None;
        if let Some(j) = self.join.take() {
            let _ = j.join();
        }
    }
}
