//! Wi-Fi bridge packet (UDP). Buttons use the XInput `wButtons` bit layout so the PC side can
//! hand them straight to a virtual Xbox 360/One controller driver.
//!
//! offset size field
//!   0     4   magic "XCT1"
//!   4     4   sequence number (u32 LE)
//!   8     2   wButtons (u16 LE, XInput bits)
//!  10     1   left trigger 0..255
//!  11     1   right trigger 0..255
//!  12     8   LX, LY, RX, RY (i16 LE, up is positive like XInput)

use crate::pad::*;

pub const MAGIC: &[u8; 4] = b"XCT1";
pub const LEN: usize = 20;

pub fn xinput_buttons(bits: u16) -> u16 {
    let map = [
        (UP, 0x0001), (DOWN, 0x0002), (LEFT, 0x0004), (RIGHT, 0x0008),
        (MENU, 0x0010), (VIEW, 0x0020), (L3, 0x0040), (R3, 0x0080),
        (LB, 0x0100), (RB, 0x0200), (XBOX, 0x0400),
        (A, 0x1000), (B, 0x2000), (X, 0x4000), (Y, 0x8000),
    ];
    let mut out = 0u16;
    for (m, x) in map {
        if bits & m != 0 {
            out |= x;
        }
    }
    out
}

fn stick(v: f32) -> i16 {
    (v.clamp(-1.0, 1.0) * 32767.0).round() as i16
}

pub fn encode(p: &Pad, seq: u32) -> [u8; LEN] {
    let mut o = [0u8; LEN];
    o[0..4].copy_from_slice(MAGIC);
    o[4..8].copy_from_slice(&seq.to_le_bytes());
    o[8..10].copy_from_slice(&xinput_buttons(p.bits).to_le_bytes());
    o[10] = (p.lt.clamp(0.0, 1.0) * 255.0).round() as u8;
    o[11] = (p.rt.clamp(0.0, 1.0) * 255.0).round() as u8;
    // XInput y axes point up, the pad's point down.
    o[12..14].copy_from_slice(&stick(p.lx).to_le_bytes());
    o[14..16].copy_from_slice(&stick(-p.ly).to_le_bytes());
    o[16..18].copy_from_slice(&stick(p.rx).to_le_bytes());
    o[18..20].copy_from_slice(&stick(-p.ry).to_le_bytes());
    o
}

#[derive(Debug, PartialEq)]
pub struct Decoded {
    pub seq: u32,
    pub buttons: u16,
    pub lt: u8,
    pub rt: u8,
    pub axes: [i16; 4],
}

pub fn decode(b: &[u8]) -> Option<Decoded> {
    if b.len() != LEN || &b[0..4] != MAGIC {
        return None;
    }
    let i16at = |i: usize| i16::from_le_bytes([b[i], b[i + 1]]);
    Some(Decoded {
        seq: u32::from_le_bytes([b[4], b[5], b[6], b[7]]),
        buttons: u16::from_le_bytes([b[8], b[9]]),
        lt: b[10],
        rt: b[11],
        axes: [i16at(12), i16at(14), i16at(16), i16at(18)],
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn round_trip() {
        let p = Pad { bits: A | UP | LB | XBOX, lx: 0.5, ly: 1.0, rx: -1.0, ry: 0.0, lt: 1.0, rt: 0.0 };
        let d = decode(&encode(&p, 7)).unwrap();
        assert_eq!(d.seq, 7);
        assert_eq!(d.buttons, 0x1000 | 0x0001 | 0x0100 | 0x0400);
        assert_eq!(d.lt, 255);
        assert_eq!(d.axes, [16384, -32767, -32767, 0]);
    }

    #[test]
    fn rejects_junk() {
        assert!(decode(b"nope").is_none());
        let mut p = encode(&Pad::default(), 1);
        p[0] = b'Z';
        assert!(decode(&p).is_none());
    }

    #[test]
    fn known_bytes_for_the_pc_side() {
        // Keep in sync with bridge/xctroller_bridge.py's self-test.
        let p = Pad { bits: A | RIGHT, lx: 1.0, ly: 0.0, rx: 0.0, ry: 0.0, lt: 0.0, rt: 1.0 };
        let hex: String = encode(&p, 1).iter().map(|b| format!("{:02x}", b)).collect();
        assert_eq!(hex, "5843543101000000081000ffff7f000000000000");
    }
}
