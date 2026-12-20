//! From no-sdr (serverrs/src/config.rs), reduced to what the decoders need.

use serde::{Deserialize, Serialize};

/// One background decoder task.
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DecoderConfig {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub enabled: bool,
    /// Dongle whose raw IQ stream feeds this decoder. Empty matches no dongle.
    #[serde(default)]
    pub dongle_id: String,
    /// Decoder family: `ft8`, `ft4`, `ft2` or `adsb`.
    ///
    /// FT8/FT4/FT2 are slotted audio modes (12 kHz channel). ADS-B is a raw-IQ
    /// mode: it needs a window at 1090 MHz that is at least 2 MSPS wide.
    #[serde(default)]
    pub mode: String,
    /// Absolute RF frequency to decode.
    #[serde(default)]
    pub frequency_hz: i64,
    /// Requested audio passband, informational for the FT8/FT4 channelizer.
    #[serde(default)]
    pub bandwidth_hz: i32,
    /// Per-decoder history retention in days. 0 inherits
    /// `database.retentionDays`. The API hides older rows immediately; the
    /// maintenance loop deletes them at the next purge.
    #[serde(default)]
    pub retention_days: i64,
    /// Decoder-specific options reserved for later modes.
    #[serde(default, skip_serializing_if = "serde_json::Map::is_empty")]
    pub settings: serde_json::Map<String, serde_json::Value>,
}
