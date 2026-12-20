//! Called by com.mantz_it.rfanalyzer.decoders.NativeDecoder.

use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jint, jlong, jstring};
use jni::JNIEnv;

use crate::engine::{Engine, Samples};

/// # Safety
/// `handle` comes from `start` and the Kotlin side does not use it after `stop`.
unsafe fn engine<'a>(handle: jlong) -> Option<&'a Engine> {
    (handle as *const Engine).as_ref()
}

#[no_mangle]
pub extern "system" fn Java_com_mantz_1it_rfanalyzer_decoders_NativeDecoder_start(
    mut env: JNIEnv, _: JClass, mode: JString, frequency: jlong, bandwidth: jint, settings: JString,
) -> jlong {
    let Ok(mode) = env.get_string(&mode).map(String::from) else { return 0 };
    let settings = env.get_string(&settings).map(String::from).unwrap_or_default();
    Engine::start(&mode, frequency, bandwidth, &settings).map(|e| Box::into_raw(Box::new(e)) as jlong).unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_mantz_1it_rfanalyzer_decoders_NativeDecoder_push(
    env: JNIEnv, _: JClass, handle: jlong, iq: JByteArray, length: jint, center: jlong, rate: jint,
) -> jboolean {
    let Some(e) = (unsafe { engine(handle) }) else { return 0 };
    let size = env.get_array_length(&iq).unwrap_or(0).min(length).max(0) & !1;
    let mut bytes = vec![0i8; size as usize];
    if rate <= 0 || env.get_byte_array_region(&iq, 0, &mut bytes).is_err() {
        return 0;
    }
    let iq = bytes.into_iter().map(|b| b as u8).collect();
    e.push(Samples { center_hz: center as f64, rate: rate as u32, iq }) as jboolean
}

#[no_mangle]
pub extern "system" fn Java_com_mantz_1it_rfanalyzer_decoders_NativeDecoder_poll(env: JNIEnv, _: JClass, handle: jlong) -> jstring {
    let json = unsafe { engine(handle) }.map(|e| e.poll()).unwrap_or_else(|| "[]".into());
    env.new_string(json).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_mantz_1it_rfanalyzer_decoders_NativeDecoder_dropped(_: JNIEnv, _: JClass, handle: jlong) -> jlong {
    unsafe { engine(handle) }.map(|e| e.dropped() as jlong).unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_mantz_1it_rfanalyzer_decoders_NativeDecoder_stop(_: JNIEnv, _: JClass, handle: jlong) {
    if handle != 0 {
        drop(unsafe { Box::from_raw(handle as *mut Engine) });
    }
}
