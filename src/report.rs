//! Bluetooth HID input report, laid out like the Xbox wireless controller's Bluetooth report
//! (report id 1): 4 x 16-bit stick axes, 2 x 10-bit triggers, hat switch, 15 buttons, share.

use crate::pad::*;

/// HID report descriptor: one gamepad, report id 1, 16 data bytes.
pub const DESCRIPTOR: &[u8] = &[
    0x05, 0x01, 0x09, 0x05, 0xA1, 0x01, // Generic Desktop, Game Pad, Application
    0x85, 0x01, //   Report ID 1
    // Left stick
    0x09, 0x01, 0xA1, 0x00, 0x09, 0x30, 0x09, 0x31, 0x15, 0x00, 0x27, 0xFF, 0xFF, 0x00, 0x00, 0x95, 0x02,
    0x75, 0x10, 0x81, 0x02, 0xC0,
    // Right stick
    0x09, 0x01, 0xA1, 0x00, 0x09, 0x32, 0x09, 0x35, 0x15, 0x00, 0x27, 0xFF, 0xFF, 0x00, 0x00, 0x95, 0x02,
    0x75, 0x10, 0x81, 0x02, 0xC0,
    // Left trigger (brake), 10 bits + 6 padding
    0x05, 0x02, 0x09, 0xC5, 0x15, 0x00, 0x26, 0xFF, 0x03, 0x95, 0x01, 0x75, 0x0A, 0x81, 0x02, 0x15, 0x00,
    0x25, 0x00, 0x75, 0x06, 0x95, 0x01, 0x81, 0x03,
    // Right trigger (accelerator), 10 bits + 6 padding
    0x05, 0x02, 0x09, 0xC4, 0x15, 0x00, 0x26, 0xFF, 0x03, 0x95, 0x01, 0x75, 0x0A, 0x81, 0x02, 0x15, 0x00,
    0x25, 0x00, 0x75, 0x06, 0x95, 0x01, 0x81, 0x03,
    // Hat switch (d-pad), 4 bits + 4 padding
    0x05, 0x01, 0x09, 0x39, 0x15, 0x01, 0x25, 0x08, 0x35, 0x00, 0x46, 0x3B, 0x01, 0x66, 0x14, 0x00, 0x75,
    0x04, 0x95, 0x01, 0x81, 0x42, 0x75, 0x04, 0x95, 0x01, 0x15, 0x00, 0x25, 0x00, 0x35, 0x00, 0x45, 0x00,
    0x65, 0x00, 0x81, 0x03,
    // 15 buttons + 1 padding
    0x05, 0x09, 0x19, 0x01, 0x29, 0x0F, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x0F, 0x81, 0x02, 0x75,
    0x01, 0x95, 0x01, 0x81, 0x03,
    // Share (Consumer: Record) + 7 padding
    0x05, 0x0C, 0x0A, 0xB2, 0x00, 0x15, 0x00, 0x25, 0x01, 0x95, 0x01, 0x75, 0x01, 0x81, 0x02, 0x75, 0x07,
    0x95, 0x01, 0x81, 0x03, 0xC0,
];

pub const REPORT_ID: u8 = 1;
pub const REPORT_LEN: usize = 16;

/// 0 = centred, then 1 = up and clockwise to 8 = up-left.
pub fn hat(bits: u16) -> u8 {
    let mut u = bits & UP != 0;
    let mut d = bits & DOWN != 0;
    let mut l = bits & LEFT != 0;
    let mut r = bits & RIGHT != 0;
    if u && d {
        u = false;
        d = false;
    }
    if l && r {
        l = false;
        r = false;
    }
    match (u, r, d, l) {
        (true, false, false, false) => 1,
        (true, true, false, false) => 2,
        (false, true, false, false) => 3,
        (false, true, true, false) => 4,
        (false, false, true, false) => 5,
        (false, false, true, true) => 6,
        (false, false, false, true) => 7,
        (true, false, false, true) => 8,
        _ => 0,
    }
}

fn axis(v: f32) -> u16 {
    ((v.clamp(-1.0, 1.0) + 1.0) * 0.5 * 65535.0).round() as u16
}

fn trigger(v: f32) -> u16 {
    (v.clamp(0.0, 1.0) * 1023.0).round() as u16
}

/// The report body (without the report id byte; Android's sendReport takes the id separately).
/// `share` is false for the Xbox One model, which has no Share button.
pub fn build(p: &Pad, share: bool) -> [u8; REPORT_LEN] {
    let mut out = [0u8; REPORT_LEN];
    let mut put = |i: usize, v: u16| {
        out[i] = (v & 0xFF) as u8;
        out[i + 1] = (v >> 8) as u8;
    };
    put(0, axis(p.lx));
    put(2, axis(p.ly));
    put(4, axis(p.rx));
    put(6, axis(p.ry));
    put(8, trigger(p.lt));
    put(10, trigger(p.rt));
    let mut btn: u16 = 0;
    let map = [(A, 0), (B, 1), (X, 3), (Y, 4), (LB, 6), (RB, 7), (VIEW, 10), (MENU, 11), (XBOX, 12), (L3, 13), (R3, 14)];
    for (m, bit) in map {
        if p.bits & m != 0 {
            btn |= 1 << bit;
        }
    }
    put(13, btn);
    out[12] = hat(p.bits);
    out[15] = if share && p.bits & SHARE != 0 { 1 } else { 0 };
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Walks the descriptor and adds up the bits of every Input item, so a typo in it is caught.
    fn input_bits(d: &[u8]) -> usize {
        let (mut size, mut count, mut total) = (0usize, 0usize, 0usize);
        let mut i = 0;
        while i < d.len() {
            let b = d[i];
            let n = match b & 3 {
                3 => 4,
                x => x as usize,
            };
            let mut v = 0usize;
            for k in 0..n {
                v |= (d[i + 1 + k] as usize) << (8 * k);
            }
            match b & 0xFC {
                0x74 => size = v,
                0x94 => count = v,
                0x80 => total += size * count,
                _ => {}
            }
            i += 1 + n;
        }
        total
    }

    #[test]
    fn descriptor_matches_report_length() {
        assert_eq!(input_bits(DESCRIPTOR), REPORT_LEN * 8);
    }

    #[test]
    fn descriptor_is_balanced() {
        let (mut open, mut close) = (0, 0);
        let mut i = 0;
        while i < DESCRIPTOR.len() {
            let b = DESCRIPTOR[i];
            if b == 0xA1 { open += 1; }
            if b == 0xC0 { close += 1; }
            i += 1 + match b & 3 { 3 => 4, x => x as usize };
        }
        assert_eq!(open, close);
    }

    #[test]
    fn idle_is_centred() {
        let r = build(&Pad::default(), true);
        assert_eq!(u16::from_le_bytes([r[0], r[1]]), 32768);
        assert_eq!(&r[8..12], &[0, 0, 0, 0]);
        assert_eq!(r[12], 0);
        assert_eq!(&r[13..], &[0, 0, 0]);
    }

    #[test]
    fn buttons_land_on_xbox_usages() {
        let p = Pad { bits: A | Y | LB | MENU, ..Pad::default() };
        let r = build(&p, true);
        let b = u16::from_le_bytes([r[13], r[14]]);
        assert_eq!(b, (1 << 0) | (1 << 4) | (1 << 6) | (1 << 11));
    }

    #[test]
    fn share_only_on_series() {
        let p = Pad { bits: SHARE, ..Pad::default() };
        assert_eq!(build(&p, true)[15], 1);
        assert_eq!(build(&p, false)[15], 0);
    }

    #[test]
    fn hat_directions() {
        assert_eq!(hat(UP), 1);
        assert_eq!(hat(UP | RIGHT), 2);
        assert_eq!(hat(RIGHT), 3);
        assert_eq!(hat(DOWN | RIGHT), 4);
        assert_eq!(hat(DOWN), 5);
        assert_eq!(hat(DOWN | LEFT), 6);
        assert_eq!(hat(LEFT), 7);
        assert_eq!(hat(UP | LEFT), 8);
        assert_eq!(hat(UP | DOWN), 0);
        assert_eq!(hat(0), 0);
    }

    #[test]
    fn axes_and_triggers_scale() {
        let p = Pad { lx: 1.0, ly: -1.0, lt: 1.0, rt: 0.5, ..Pad::default() };
        let r = build(&p, true);
        assert_eq!(u16::from_le_bytes([r[0], r[1]]), 65535);
        assert_eq!(u16::from_le_bytes([r[2], r[3]]), 0);
        assert_eq!(u16::from_le_bytes([r[8], r[9]]), 1023);
        assert_eq!(u16::from_le_bytes([r[10], r[11]]), 512);
    }
}
