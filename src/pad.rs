//! The gamepad state shared by every output (Bluetooth HID report, Wi-Fi packet, drawing).

pub const A: u16 = 1 << 0;
pub const B: u16 = 1 << 1;
pub const X: u16 = 1 << 2;
pub const Y: u16 = 1 << 3;
pub const LB: u16 = 1 << 4;
pub const RB: u16 = 1 << 5;
pub const VIEW: u16 = 1 << 6;
pub const MENU: u16 = 1 << 7;
pub const XBOX: u16 = 1 << 8;
pub const L3: u16 = 1 << 9;
pub const R3: u16 = 1 << 10;
pub const SHARE: u16 = 1 << 11;
pub const UP: u16 = 1 << 12;
pub const DOWN: u16 = 1 << 13;
pub const LEFT: u16 = 1 << 14;
pub const RIGHT: u16 = 1 << 15;

/// Sticks are -1..1 with screen orientation (y grows downwards). Triggers are 0..1.
#[derive(Clone, Copy, Default, PartialEq, Debug)]
pub struct Pad {
    pub bits: u16,
    pub lx: f32,
    pub ly: f32,
    pub rx: f32,
    pub ry: f32,
    pub lt: f32,
    pub rt: f32,
}

impl Pad {
    pub fn has(&self, b: u16) -> bool {
        self.bits & b != 0
    }
}
