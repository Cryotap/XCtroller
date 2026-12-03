//! JNI entry points for com.xctroller.app.Native.

use crate::engine::Engine;
use crate::layout::{self, Model};
use crate::{packet, report, sg};
use jni::objects::{JByteArray, JClass};
use jni::sys::{jboolean, jbyteArray, jfloat, jint, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::sync::Mutex;

static ENGINE: Mutex<Option<Engine>> = Mutex::new(None);

fn with<T>(f: impl FnOnce(&mut Engine) -> T) -> T {
    let mut g = ENGINE.lock().unwrap_or_else(|e| e.into_inner());
    f(g.get_or_insert_with(|| Engine::new(Model::Series)))
}

fn text(env: &mut JNIEnv, s: &str) -> jstring {
    env.new_string(s).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

fn bytes(env: &mut JNIEnv, b: &[u8]) -> jbyteArray {
    env.byte_array_from_slice(b).map(|a| a.into_raw()).unwrap_or(std::ptr::null_mut())
}

fn jb(b: bool) -> jboolean {
    if b { JNI_TRUE } else { JNI_FALSE }
}

/// 0 = Xbox One, 1 = Xbox Series X. Returns the drawing description for that model.
#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_selectModel(mut env: JNIEnv, _c: JClass, model: jint) -> jstring {
    let m = Model::from_i32(model);
    with(|e| e.set_model(m));
    text(&mut env, &layout::describe(m))
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_describe(mut env: JNIEnv, _c: JClass, model: jint) -> jstring {
    text(&mut env, &layout::describe(Model::from_i32(model)))
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_touchDown(_e: JNIEnv, _c: JClass, id: jint, x: jfloat, y: jfloat, now: jlong) {
    with(|e| e.down(id, x, y, now.max(0) as u64));
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_touchMove(_e: JNIEnv, _c: JClass, id: jint, x: jfloat, y: jfloat) {
    with(|e| e.moved(id, x, y));
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_touchUp(_e: JNIEnv, _c: JClass, id: jint, now: jlong) {
    with(|e| e.up(id, now.max(0) as u64));
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_cancelAll(_e: JNIEnv, _c: JClass) {
    with(|e| e.cancel_all());
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_tick(_e: JNIEnv, _c: JClass, now: jlong) -> jboolean {
    jb(with(|e| e.tick(now.max(0) as u64)))
}

/// True once after every change to the pad (or after selecting a model).
#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_takeDirty(_e: JNIEnv, _c: JClass) -> jboolean {
    jb(with(|e| e.take_dirty()))
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_bits(_e: JNIEnv, _c: JClass) -> jint {
    with(|e| e.pad().bits as jint)
}

/// 0..3 = left x, left y, right x, right y; 4, 5 = left, right trigger.
#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_axis(_e: JNIEnv, _c: JClass, i: jint) -> jfloat {
    let p = with(|e| e.pad());
    match i {
        0 => p.lx,
        1 => p.ly,
        2 => p.rx,
        3 => p.ry,
        4 => p.lt,
        _ => p.rt,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_hidDescriptor(mut env: JNIEnv, _c: JClass) -> jbyteArray {
    bytes(&mut env, report::DESCRIPTOR)
}

/// The 16-byte body of HID report id 1 for the selected model.
#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_hidReport(mut env: JNIEnv, _c: JClass) -> jbyteArray {
    let (p, series) = with(|e| (e.pad(), e.model() == Model::Series));
    bytes(&mut env, &report::build(&p, series))
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_packet(mut env: JNIEnv, _c: JClass, seq: jint) -> jbyteArray {
    let p = with(|e| e.pad());
    bytes(&mut env, &packet::encode(&p, seq as u32))
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_hidReportId(_e: JNIEnv, _c: JClass) -> jint {
    report::REPORT_ID as jint
}

// ---- console navigation (Xbox SmartGlass); crypto and sockets are done in Kotlin ------------------

fn vec_of(env: &mut JNIEnv, a: &JByteArray) -> Vec<u8> {
    env.convert_byte_array(a).unwrap_or_default()
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_sgDiscovery(mut env: JNIEnv, _c: JClass) -> jbyteArray {
    bytes(&mut env, &sg::discovery_request())
}

/// The console's 64-byte public key from a discovery response, or an empty array.
#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_sgPublicKey(mut env: JNIEnv, _c: JClass, packet: JByteArray) -> jbyteArray {
    let p = vec_of(&mut env, &packet);
    let key = sg::discovery_certificate(&p).and_then(sg::certificate_public_key);
    match key {
        Some(k) => bytes(&mut env, &k),
        None => bytes(&mut env, &[]),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_sgConnectPlain(mut env: JNIEnv, _c: JClass) -> jbyteArray {
    bytes(&mut env, &sg::connect_protected_plain())
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_sgConnectFrame(
    mut env: JNIEnv,
    _c: JClass,
    uuid: JByteArray,
    pubkey: JByteArray,
    key_mode: jint,
    iv: JByteArray,
    prot_len: jint,
    enc: JByteArray,
) -> jbyteArray {
    let u = vec_of(&mut env, &uuid);
    let k = vec_of(&mut env, &pubkey);
    let i = vec_of(&mut env, &iv);
    let e = vec_of(&mut env, &enc);
    if u.len() != 16 || k.len() != 64 || i.len() != 16 {
        return bytes(&mut env, &[]);
    }
    let (mut ua, mut ka, mut ia) = ([0u8; 16], [0u8; 64], [0u8; 16]);
    ua.copy_from_slice(&u);
    ka.copy_from_slice(&k);
    ia.copy_from_slice(&i);
    bytes(&mut env, &sg::connect_frame(&ua, &ka, key_mode as u8, &ia, prot_len as u16, &e))
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_sgMsgHeader(
    mut env: JNIEnv,
    _c: JClass,
    seq: jint,
    source: jint,
    msg_type: jint,
    need_ack: jboolean,
    channel: jlong,
    prot_len: jint,
) -> jbyteArray {
    let flags = sg::message_flags(msg_type as u16, need_ack != 0);
    bytes(&mut env, &sg::message_header(seq as u32, 0, source as u32, flags, channel as u64, prot_len as u16))
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_sgLocalJoin(mut env: JNIEnv, _c: JClass) -> jbyteArray {
    bytes(&mut env, &sg::local_join_payload())
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_sgChannelStart(mut env: JNIEnv, _c: JClass, request_id: jint) -> jbyteArray {
    bytes(&mut env, &sg::channel_start_payload(request_id as u32))
}

#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_sgAck(mut env: JNIEnv, _c: JClass, low: jint, seq: jint) -> jbyteArray {
    bytes(&mut env, &sg::ack_payload(low as u32, &[seq as u32]))
}

/// Gamepad frame for the current pad state.
#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_sgGamepad(mut env: JNIEnv, _c: JClass, timestamp: jlong, nav: jboolean) -> jbyteArray {
    let p = with(|e| e.pad());
    bytes(&mut env, &sg::gamepad_payload(timestamp as u64, &p, nav != 0))
}

/// Pads data the way the console expects before AES encryption.
#[no_mangle]
pub extern "system" fn Java_com_xctroller_app_Native_sgPad16(mut env: JNIEnv, _c: JClass, data: JByteArray) -> jbyteArray {
    let d = vec_of(&mut env, &data);
    bytes(&mut env, &sg::pad16(&d))
}
