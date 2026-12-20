//! From no-sdr (serverrs/src/ws/protocol.rs), reduced to what the decoders need.

use serde_json::Value;

pub const MSG_DECODER: u8 = 0x06;
pub const MSG_DECODER_SCOPE: u8 = 0x0E;
pub const MSG_ANALYSIS_SCOPE: u8 = 0x0F;

pub fn pack_decoder_message(decoder_type: &str, data: Value) -> Vec<u8> {
    let value = serde_json::json!({
        "decoderType": decoder_type,
        "data": data,
    });
    let json = serde_json::to_vec(&value).unwrap_or_default();
    let mut buf = Vec::with_capacity(1 + json.len());
    buf.push(MSG_DECODER);
    buf.extend_from_slice(&json);
    buf
}

pub fn pack_decoder_scope(
    start_hz: f64,
    hz_per_bin: f32,
    min_db: f32,
    max_db: f32,
    bins: &[u8],
) -> Vec<u8> {
    pack_scope(
        MSG_DECODER_SCOPE,
        start_hz,
        hz_per_bin,
        min_db,
        max_db,
        bins,
    )
}

pub fn pack_analysis_scope(
    start_hz: f64,
    hz_per_bin: f32,
    min_db: f32,
    max_db: f32,
    bins: &[u8],
) -> Vec<u8> {
    pack_scope(
        MSG_ANALYSIS_SCOPE,
        start_hz,
        hz_per_bin,
        min_db,
        max_db,
        bins,
    )
}

fn pack_scope(
    msg_type: u8,
    start_hz: f64,
    hz_per_bin: f32,
    min_db: f32,
    max_db: f32,
    bins: &[u8],
) -> Vec<u8> {
    let mut buf = Vec::with_capacity(24 + bins.len());
    buf.push(msg_type);
    buf.push(1); // version
    buf.push(0); // flags
    buf.extend_from_slice(&0u16.to_le_bytes()); // reserved
    buf.extend_from_slice(&start_hz.to_le_bytes());
    buf.extend_from_slice(&(bins.len() as u32).to_le_bytes());
    buf.extend_from_slice(&hz_per_bin.to_le_bytes());
    buf.extend_from_slice(&(min_db.round() as i16).to_le_bytes());
    buf.extend_from_slice(&(max_db.round() as i16).to_le_bytes());
    buf.extend_from_slice(bins);
    buf
}
