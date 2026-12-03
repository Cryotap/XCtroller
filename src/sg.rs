//! Xbox SmartGlass packets: the console's built-in network remote control (UDP port 5050).
//! This file only builds and picks apart bytes (no encryption, no sockets) so it can be tested;
//! Kotlin does the AES/HMAC/ECDH with javax.crypto and the networking.
//!
//! Layouts follow the OpenXbox SmartGlass protocol notes. All numbers are big-endian.

use crate::pad::*;

pub const PORT: u16 = 5050;

pub const T_CONNECT_REQ: u16 = 0xCC00;
pub const T_DISCOVERY_REQ: u16 = 0xDD00;

/// Message types (low 12 bits of the flags field).
pub const M_ACK: u16 = 0x001;
pub const M_LOCAL_JOIN: u16 = 0x003;
pub const M_CHANNEL_START: u16 = 0x026;
pub const M_GAMEPAD: u16 = 0xF0A;

pub const FLAG_VERSION2: u16 = 0x8000; // version 2 lives in the top two bits (0xC000 mask)
pub const FLAG_NEED_ACK: u16 = 0x2000;

/// Channel the console uses for acknowledgements.
pub const ACK_CHANNEL: u64 = 0x1000_0000_0000_0000;

/// SystemInput service channel fa20b8ca-66fb-46e0-adb6-0b978a59d35f.
pub const GUID_INPUT: [u8; 16] = [
    0xfa, 0x20, 0xb8, 0xca, 0x66, 0xfb, 0x46, 0xe0, 0xad, 0xb6, 0x0b, 0x97, 0x8a, 0x59, 0xd3, 0x5f,
];

pub const MESSAGE_HEADER_LEN: usize = 26;
pub const MAC_LEN: usize = 32;

fn be16(v: &mut Vec<u8>, x: u16) {
    v.extend_from_slice(&x.to_be_bytes());
}
fn be32(v: &mut Vec<u8>, x: u32) {
    v.extend_from_slice(&x.to_be_bytes());
}
fn be64(v: &mut Vec<u8>, x: u64) {
    v.extend_from_slice(&x.to_be_bytes());
}

/// uint16 length, the bytes, then a zero byte.
pub fn sg_string(s: &str) -> Vec<u8> {
    let mut v = Vec::new();
    be16(&mut v, s.len() as u16);
    v.extend_from_slice(s.as_bytes());
    v.push(0);
    v
}

/// SimpleMessage header: type, unprotected length, [protected length], version.
fn simple_header(ptype: u16, unprot: u16, prot: Option<u16>, version: u16) -> Vec<u8> {
    let mut v = Vec::new();
    be16(&mut v, ptype);
    be16(&mut v, unprot);
    if let Some(p) = prot {
        be16(&mut v, p);
    }
    be16(&mut v, version);
    v
}

/// Plain discovery request (answered with the console's name and certificate).
pub fn discovery_request() -> Vec<u8> {
    let mut payload = Vec::new();
    be32(&mut payload, 0); // flags
    be16(&mut payload, 8); // client type: Android
    be16(&mut payload, 0); // min version
    be16(&mut payload, 2); // max version
    let mut v = simple_header(T_DISCOVERY_REQ, payload.len() as u16, None, 0);
    v.extend(payload);
    v
}

/// Finds the console's certificate at the end of a discovery response. Looks for the length-prefixed
/// DER blob rather than trusting field offsets, which vary with the console name's length.
pub fn discovery_certificate(buf: &[u8]) -> Option<&[u8]> {
    if buf.len() < 12 || u16::from_be_bytes([buf[0], buf[1]]) != 0xDD01 {
        return None;
    }
    for p in 6..buf.len().saturating_sub(4) {
        let len = u16::from_be_bytes([buf[p], buf[p + 1]]) as usize;
        if len > 64 && p + 2 + len == buf.len() && buf[p + 2] == 0x30 {
            return Some(&buf[p + 2..]);
        }
    }
    None
}

/// The console's P-256 public key (X then Y, 64 bytes) from its X.509 certificate.
pub fn certificate_public_key(cert: &[u8]) -> Option<[u8; 64]> {
    // SubjectPublicKeyInfo ends in: BIT STRING, length 66, no unused bits, uncompressed point 04 X Y.
    let pat = [0x03u8, 0x42, 0x00, 0x04];
    let pos = cert.windows(4).position(|w| w == pat)?;
    let start = pos + 4;
    if cert.len() < start + 64 {
        return None;
    }
    let mut k = [0u8; 64];
    k.copy_from_slice(&cert[start..start + 64]);
    Some(k)
}

/// Plain-text body of the connect request for an anonymous connection (no Microsoft sign-in).
pub fn connect_protected_plain() -> Vec<u8> {
    let mut v = Vec::new();
    v.extend(sg_string("")); // user hash
    v.extend(sg_string("")); // auth token
    be32(&mut v, 0); // request number
    be32(&mut v, 0); // request group start
    be32(&mut v, 1); // request group end
    v
}

/// Connect request without its trailing HMAC. `key_mode` 0 sends X||Y (64 bytes), 1 sends 04||X||Y (65 bytes).
pub fn connect_frame(uuid: &[u8; 16], pubkey: &[u8; 64], key_mode: u8, iv: &[u8; 16], prot_len: u16, encrypted: &[u8]) -> Vec<u8> {
    let mut unprot = Vec::new();
    unprot.extend_from_slice(uuid);
    be16(&mut unprot, 0); // key type: EC DH P-256
    if key_mode == 1 {
        unprot.push(0x04);
    }
    unprot.extend_from_slice(pubkey);
    unprot.extend_from_slice(iv);
    let mut v = simple_header(T_CONNECT_REQ, unprot.len() as u16, Some(prot_len), 2);
    v.extend(unprot);
    v.extend_from_slice(encrypted);
    v
}

pub fn message_flags(msg_type: u16, need_ack: bool) -> u16 {
    FLAG_VERSION2 | (if need_ack { FLAG_NEED_ACK } else { 0 }) | (msg_type & 0x0FFF)
}

/// The 26-byte header of an encrypted message packet.
pub fn message_header(seq: u32, target: u32, source: u32, flags: u16, channel: u64, prot_len: u16) -> Vec<u8> {
    let mut v = Vec::with_capacity(MESSAGE_HEADER_LEN);
    be16(&mut v, 0xD00D);
    be16(&mut v, prot_len);
    be32(&mut v, seq);
    be32(&mut v, target);
    be32(&mut v, source);
    be16(&mut v, flags);
    be64(&mut v, channel);
    v
}

pub fn local_join_payload() -> Vec<u8> {
    let mut v = Vec::new();
    be16(&mut v, 8); // device type: Android
    be16(&mut v, 1080);
    be16(&mut v, 1920);
    be16(&mut v, 96);
    be16(&mut v, 96);
    be64(&mut v, 0xFFFF_FFFF_FFFF_FFFF);
    be32(&mut v, 0); // client version
    be32(&mut v, 0); // os major
    be32(&mut v, 0); // os minor
    v.extend(sg_string("XCtroller"));
    v
}

pub fn channel_start_payload(request_id: u32) -> Vec<u8> {
    let mut v = Vec::new();
    be32(&mut v, request_id);
    be32(&mut v, 0); // title id
    v.extend_from_slice(&GUID_INPUT);
    be32(&mut v, 0); // activity id
    v
}

pub fn ack_payload(low_watermark: u32, processed: &[u32]) -> Vec<u8> {
    let mut v = Vec::new();
    be32(&mut v, low_watermark);
    be32(&mut v, processed.len() as u32);
    for p in processed {
        be32(&mut v, *p);
    }
    be32(&mut v, 0); // rejected list
    v
}

/// XCtroller's button bits to the console's gamepad bit masks.
pub fn buttons_to_sg(bits: u16) -> u16 {
    let map = [
        (XBOX, 0x0002), (MENU, 0x0004), (VIEW, 0x0008),
        (A, 0x0010), (B, 0x0020), (X, 0x0040), (Y, 0x0080),
        (UP, 0x0100), (DOWN, 0x0200), (LEFT, 0x0400), (RIGHT, 0x0800),
        (LB, 0x1000), (RB, 0x2000), (L3, 0x4000), (R3, 0x8000),
    ];
    let mut out = 0u16;
    for (m, s) in map {
        if bits & m != 0 {
            out |= s;
        }
    }
    out
}

/// Left stick pushed past halfway acts as the D-pad, because console menus react to buttons but have
/// ignored stick movement over this remote-control link.
pub fn stick_as_dpad(p: &Pad) -> u16 {
    let m = (p.lx * p.lx + p.ly * p.ly).sqrt();
    if m < 0.5 {
        return 0;
    }
    let t = 0.3827; // same 8-way wedges as the on-screen D-pad
    let (nx, ny) = (p.lx / m, p.ly / m);
    let mut b = 0;
    if ny < -t { b |= UP; }
    if ny > t { b |= DOWN; }
    if nx < -t { b |= LEFT; }
    if nx > t { b |= RIGHT; }
    b
}

/// Gamepad frame (message 0xF0A, 34 bytes). Sticks are up-positive like XInput, so the pad's
/// screen-oriented y values are flipped. With `nav` the left stick also presses the D-pad.
pub fn gamepad_payload(timestamp: u64, p: &Pad, nav: bool) -> Vec<u8> {
    let mut q = *p;
    if nav {
        q.bits |= stick_as_dpad(p);
    }
    let mut v = Vec::with_capacity(34);
    be64(&mut v, timestamp);
    be16(&mut v, buttons_to_sg(q.bits));
    for f in [q.lt, q.rt, q.lx, -q.ly, q.rx, -q.ry] {
        v.extend_from_slice(&f.to_be_bytes());
    }
    v
}

/// Pads to a 16-byte multiple the way the console does: PKCS#7-style fill, but nothing at all when
/// the data is already aligned.
pub fn pad16(data: &[u8]) -> Vec<u8> {
    let mut v = data.to_vec();
    let rem = v.len() % 16;
    if rem != 0 {
        let n = 16 - rem;
        v.extend(std::iter::repeat(n as u8).take(n));
    }
    v
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn discovery_request_bytes() {
        let hex: String = discovery_request().iter().map(|b| format!("{:02x}", b)).collect();
        assert_eq!(hex, "dd00000a0000".to_string() + "00000000" + "0008" + "0000" + "0002");
    }

    #[test]
    fn sg_string_has_length_and_terminator() {
        assert_eq!(sg_string(""), vec![0, 0, 0]);
        assert_eq!(sg_string("ab"), vec![0, 2, b'a', b'b', 0]);
    }

    #[test]
    fn finds_certificate_and_key_in_a_discovery_response() {
        let mut cert = vec![0x30, 0x82, 0x01, 0x00];
        cert.extend(std::iter::repeat(7u8).take(150));
        cert.extend_from_slice(&[0x03, 0x42, 0x00, 0x04]);
        let key: Vec<u8> = (0..64u8).collect();
        cert.extend(&key);
        cert.extend(std::iter::repeat(9u8).take(20));
        let mut pkt = vec![0xDD, 0x01, 0x01, 0x00, 0x00, 0x02];
        pkt.extend_from_slice(&[0, 0, 0, 1, 0, 1]); // flags, type
        pkt.extend(sg_string("MyXbox"));
        pkt.extend(sg_string("DEADBEEF"));
        pkt.extend_from_slice(&[0, 0, 0, 0]); // last error
        pkt.extend_from_slice(&(cert.len() as u16).to_be_bytes());
        pkt.extend(&cert);
        let found = discovery_certificate(&pkt).expect("cert");
        assert_eq!(found, &cert[..]);
        assert_eq!(certificate_public_key(found).unwrap().to_vec(), key);
    }

    #[test]
    fn junk_is_not_a_certificate() {
        assert!(discovery_certificate(b"hello").is_none());
        assert!(certificate_public_key(&[1, 2, 3]).is_none());
    }

    #[test]
    fn protected_connect_body_is_18_bytes() {
        let p = connect_protected_plain();
        assert_eq!(p.len(), 18);
        assert_eq!(&p[6..], &[0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1]);
        assert_eq!(pad16(&p).len(), 32);
        assert_eq!(&pad16(&p)[18..], &[14u8; 14][..]);
    }

    #[test]
    fn no_padding_when_aligned() {
        assert_eq!(pad16(&[1u8; 16]).len(), 16);
        assert_eq!(pad16(&[1u8; 12]), [vec![1u8; 12], vec![4u8; 4]].concat());
    }

    #[test]
    fn connect_frame_layout() {
        let key = [5u8; 64];
        let f0 = connect_frame(&[1; 16], &key, 0, &[2; 16], 18, &[3; 32]);
        // header 8 + uuid 16 + type 2 + key 64 + iv 16 + body 32
        assert_eq!(f0.len(), 8 + 16 + 2 + 64 + 16 + 32);
        assert_eq!(&f0[0..8], &[0xCC, 0x00, 0x00, 98, 0x00, 18, 0x00, 2]);
        assert_eq!(&f0[24..26], &[0, 0]);
        let f1 = connect_frame(&[1; 16], &key, 1, &[2; 16], 18, &[3; 32]);
        assert_eq!(f1.len(), f0.len() + 1);
        assert_eq!(f1[26], 0x04);
    }

    #[test]
    fn message_header_layout() {
        let h = message_header(5, 0, 9, message_flags(M_CHANNEL_START, true), 0, 28);
        assert_eq!(h.len(), MESSAGE_HEADER_LEN);
        assert_eq!(&h[0..4], &[0xD0, 0x0D, 0, 28]);
        assert_eq!(&h[4..8], &[0, 0, 0, 5]);
        assert_eq!(&h[12..16], &[0, 0, 0, 9]);
        assert_eq!(u16::from_be_bytes([h[16], h[17]]), 0x8000 | 0x2000 | 0x26);
        assert_eq!(message_flags(M_GAMEPAD, false), 0x8F0A);
    }

    #[test]
    fn payload_sizes() {
        assert_eq!(channel_start_payload(1).len(), 28);
        assert_eq!(local_join_payload().len(), 0x1E + 2 + 9 + 1);
        assert_eq!(ack_payload(3, &[3]).len(), 4 + 4 + 4 + 4);
        assert_eq!(gamepad_payload(1, &Pad::default(), false).len(), 34);
    }

    #[test]
    fn gamepad_buttons_and_axes() {
        let p = Pad { bits: A | UP | LB | MENU, lx: 0.5, ly: 1.0, lt: 1.0, ..Pad::default() };
        let g = gamepad_payload(0x0102, &p, false);
        assert_eq!(u16::from_be_bytes([g[8], g[9]]), 0x0010 | 0x0100 | 0x1000 | 0x0004);
        assert_eq!(f32::from_be_bytes([g[10], g[11], g[12], g[13]]), 1.0);
        assert_eq!(f32::from_be_bytes([g[18], g[19], g[20], g[21]]), 0.5);
        assert_eq!(f32::from_be_bytes([g[22], g[23], g[24], g[25]]), -1.0);
    }

    #[test]
    fn left_stick_can_press_the_dpad() {
        let up = Pad { ly: -0.9, ..Pad::default() };
        let g = gamepad_payload(1, &up, true);
        assert_eq!(u16::from_be_bytes([g[8], g[9]]), 0x0100);
        let off = gamepad_payload(1, &up, false);
        assert_eq!(u16::from_be_bytes([off[8], off[9]]), 0);
        let diag = Pad { lx: 0.8, ly: 0.8, ..Pad::default() };
        assert_eq!(stick_as_dpad(&diag), DOWN | RIGHT);
        let small = Pad { lx: 0.3, ..Pad::default() };
        assert_eq!(stick_as_dpad(&small), 0);
    }

    #[test]
    fn every_button_maps_to_a_distinct_bit() {
        let all = [A, B, X, Y, LB, RB, VIEW, MENU, XBOX, L3, R3, UP, DOWN, LEFT, RIGHT];
        let mut seen = 0u16;
        for b in all {
            let s = buttons_to_sg(b);
            assert!(s != 0 && seen & s == 0);
            seen |= s;
        }
        assert_eq!(buttons_to_sg(SHARE), 0);
    }
}
