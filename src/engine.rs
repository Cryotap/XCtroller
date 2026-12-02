//! Turns finger positions into gamepad state. Handles many fingers at once: sticks follow the
//! finger relative to where it landed, triggers read how far down they are pressed, the d-pad
//! reads the direction from its centre, and buttons can be rolled across with a thumb.

use crate::layout::*;
use crate::pad::*;

const STICK_TRAVEL: f32 = 60.0;
const STICK_DEADZONE: f32 = 0.06;
const DPAD_DEADZONE: f32 = 14.0;
/// A quick tap on a stick that barely moves counts as pressing it in (L3 / R3).
const TAP_MS: u64 = 300;
const TAP_TRAVEL: f32 = 10.0;
const CLICK_MS: u64 = 90;

#[derive(Clone, Copy, Debug)]
struct Touch {
    id: i32,
    /// index into `controls`; None when a button/d-pad finger has slid off everything
    ci: Option<usize>,
    sx: f32,
    sy: f32,
    x: f32,
    y: f32,
    t0: u64,
    travel: f32,
}

pub struct Engine {
    model: Model,
    controls: Vec<Control>,
    touches: Vec<Touch>,
    click_until: [u64; 2],
    click_on: [bool; 2],
    pad: Pad,
    dirty: bool,
}

fn dpad_bits(dx: f32, dy: f32) -> u16 {
    let d = (dx * dx + dy * dy).sqrt();
    if d < DPAD_DEADZONE {
        return 0;
    }
    // cos(67.5 deg): both axes on in the diagonal wedges, one in the straight ones.
    let t = 0.3827;
    let (nx, ny) = (dx / d, dy / d);
    let mut b = 0;
    if ny < -t { b |= UP; }
    if ny > t { b |= DOWN; }
    if nx < -t { b |= LEFT; }
    if nx > t { b |= RIGHT; }
    b
}

impl Engine {
    pub fn new(model: Model) -> Engine {
        Engine {
            model,
            controls: controls(model),
            touches: Vec::new(),
            click_until: [0; 2],
            click_on: [false; 2],
            pad: Pad::default(),
            dirty: true,
        }
    }

    pub fn model(&self) -> Model {
        self.model
    }

    pub fn set_model(&mut self, m: Model) {
        if m != self.model {
            *self = Engine::new(m);
        }
    }

    pub fn pad(&self) -> Pad {
        self.pad
    }

    pub fn take_dirty(&mut self) -> bool {
        std::mem::replace(&mut self.dirty, false)
    }

    /// Best control under a point. `only_buttons` limits it to things a sliding finger may switch to.
    fn hit(&self, x: f32, y: f32, only_buttons: bool) -> Option<usize> {
        let mut best: Option<(usize, f32)> = None;
        for (i, c) in self.controls.iter().enumerate() {
            if only_buttons && !matches!(c.kind, Kind::Btn(_) | Kind::Dpad) {
                continue;
            }
            if let Some(s) = c.score(x, y) {
                // Buttons win over the big stick/d-pad areas they sit near.
                let s = if matches!(c.kind, Kind::Btn(_)) { s * 0.9 } else { s };
                if best.map_or(true, |(_, b)| s < b) {
                    best = Some((i, s));
                }
            }
        }
        best.map(|(i, _)| i)
    }

    pub fn down(&mut self, id: i32, x: f32, y: f32, now: u64) {
        self.touches.retain(|t| t.id != id);
        if let Some(ci) = self.hit(x, y, false) {
            self.touches.push(Touch { id, ci: Some(ci), sx: x, sy: y, x, y, t0: now, travel: 0.0 });
            self.recompute();
        }
    }

    pub fn moved(&mut self, id: i32, x: f32, y: f32) {
        let Some(pos) = self.touches.iter().position(|t| t.id == id) else { return };
        let mut t = self.touches[pos];
        t.travel = t.travel.max(((x - t.sx).powi(2) + (y - t.sy).powi(2)).sqrt());
        t.x = x;
        t.y = y;
        if let Some(ci) = t.ci {
            if matches!(self.controls[ci].kind, Kind::Btn(_) | Kind::Dpad) {
                // A thumb rolling from one button to the next switches target.
                t.ci = self.hit(x, y, true);
            }
        } else {
            t.ci = self.hit(x, y, true);
        }
        self.touches[pos] = t;
        self.recompute();
    }

    pub fn up(&mut self, id: i32, now: u64) {
        let Some(pos) = self.touches.iter().position(|t| t.id == id) else { return };
        let t = self.touches.remove(pos);
        if let Some(ci) = t.ci {
            if let Kind::Stick(side) = self.controls[ci].kind {
                if t.travel < TAP_TRAVEL && now.saturating_sub(t.t0) < TAP_MS {
                    let i = if side == Side::L { 0 } else { 1 };
                    self.click_on[i] = true;
                    self.click_until[i] = now + CLICK_MS;
                }
            }
        }
        self.recompute();
    }

    pub fn cancel_all(&mut self) {
        self.touches.clear();
        self.click_on = [false; 2];
        self.recompute();
    }

    /// Call every frame; ends stick clicks. Returns true when the state changed.
    pub fn tick(&mut self, now: u64) -> bool {
        let mut changed = false;
        for i in 0..2 {
            if self.click_on[i] && now >= self.click_until[i] {
                self.click_on[i] = false;
                changed = true;
            }
        }
        if changed {
            self.recompute();
        }
        changed
    }

    fn recompute(&mut self) {
        let mut p = Pad::default();
        for t in &self.touches {
            let Some(ci) = t.ci else { continue };
            let c = &self.controls[ci];
            let (cx, cy) = c.centre();
            match c.kind {
                Kind::Btn(b) => p.bits |= b,
                Kind::Dpad => p.bits |= dpad_bits(t.x - cx, t.y - cy),
                Kind::Stick(side) => {
                    let mut vx = (t.x - t.sx) / STICK_TRAVEL;
                    let mut vy = (t.y - t.sy) / STICK_TRAVEL;
                    let m = (vx * vx + vy * vy).sqrt();
                    if m < STICK_DEADZONE {
                        vx = 0.0;
                        vy = 0.0;
                    } else if m > 1.0 {
                        vx /= m;
                        vy /= m;
                    }
                    if side == Side::L {
                        p.lx = vx;
                        p.ly = vy;
                    } else {
                        p.rx = vx;
                        p.ry = vy;
                    }
                }
                Kind::Trig(side) => {
                    if let Shape::Rect(_, y, _, h) = c.shape {
                        let frac = ((t.y - y) / h).clamp(0.0, 1.0);
                        let v = 0.3 + 0.7 * frac;
                        if side == Side::L { p.lt = p.lt.max(v) } else { p.rt = p.rt.max(v) }
                    }
                }
            }
        }
        if self.click_on[0] { p.bits |= L3; }
        if self.click_on[1] { p.bits |= R3; }
        if p != self.pad {
            self.pad = p;
            self.dirty = true;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn eng() -> Engine {
        Engine::new(Model::Series)
    }

    fn centre_of(e: &Engine, id: &str) -> (f32, f32) {
        e.controls.iter().find(|c| c.id == id).unwrap().centre()
    }

    #[test]
    fn face_buttons_press_and_release() {
        let mut e = eng();
        for (id, bit) in [("a", A), ("b", B), ("x", X), ("y", Y), ("lb", LB), ("rb", RB), ("view", VIEW), ("menu", MENU), ("xbox", XBOX), ("share", SHARE)] {
            let (x, y) = centre_of(&e, id);
            e.down(1, x, y, 0);
            assert_eq!(e.pad().bits, bit, "{id}");
            e.up(1, 1000);
            assert_eq!(e.pad().bits, 0, "{id} release");
        }
    }

    #[test]
    fn two_fingers_two_buttons() {
        let mut e = eng();
        let (ax, ay) = centre_of(&e, "a");
        let (rx, ry) = centre_of(&e, "rb");
        e.down(1, ax, ay, 0);
        e.down(2, rx, ry, 0);
        assert_eq!(e.pad().bits, A | RB);
        e.up(1, 500);
        assert_eq!(e.pad().bits, RB);
    }

    #[test]
    fn dpad_eight_ways() {
        let mut e = eng();
        let (cx, cy) = centre_of(&e, "dpad");
        let cases = [
            (0.0, -40.0, UP), (40.0, 0.0, RIGHT), (0.0, 40.0, DOWN), (-40.0, 0.0, LEFT),
            (30.0, -30.0, UP | RIGHT), (30.0, 30.0, DOWN | RIGHT), (-30.0, 30.0, DOWN | LEFT), (-30.0, -30.0, UP | LEFT),
        ];
        for (dx, dy, want) in cases {
            e.down(1, cx + dx, cy + dy, 0);
            assert_eq!(e.pad().bits, want, "{dx},{dy}");
            e.up(1, 1000);
        }
        e.down(1, cx + 3.0, cy, 0);
        assert_eq!(e.pad().bits, 0, "dead centre");
    }

    #[test]
    fn dpad_slide_changes_direction() {
        let mut e = eng();
        let (cx, cy) = centre_of(&e, "dpad");
        e.down(1, cx, cy - 40.0, 0);
        assert_eq!(e.pad().bits, UP);
        e.moved(1, cx + 40.0, cy);
        assert_eq!(e.pad().bits, RIGHT);
    }

    #[test]
    fn stick_follows_finger_and_clamps() {
        let mut e = eng();
        let (cx, cy) = centre_of(&e, "ls");
        e.down(1, cx, cy, 0);
        e.moved(1, cx + 30.0, cy);
        assert!((e.pad().lx - 0.5).abs() < 1e-3 && e.pad().ly == 0.0);
        e.moved(1, cx + 300.0, cy + 300.0);
        let p = e.pad();
        assert!(((p.lx * p.lx + p.ly * p.ly).sqrt() - 1.0).abs() < 1e-3);
        e.up(1, 2000);
        assert_eq!((e.pad().lx, e.pad().ly), (0.0, 0.0));
    }

    #[test]
    fn stick_tap_clicks_then_clears() {
        let mut e = eng();
        let (cx, cy) = centre_of(&e, "rs");
        e.down(1, cx, cy, 100);
        e.up(1, 180);
        assert!(e.pad().has(R3));
        assert!(!e.tick(200));
        assert!(e.tick(300));
        assert!(!e.pad().has(R3));
    }

    #[test]
    fn long_press_on_stick_is_not_a_click() {
        let mut e = eng();
        let (cx, cy) = centre_of(&e, "ls");
        e.down(1, cx, cy, 0);
        e.up(1, 900);
        assert!(!e.pad().has(L3));
    }

    #[test]
    fn triggers_are_analogue() {
        let mut e = eng();
        e.down(1, 200.0, 8.0, 0);
        let light = e.pad().lt;
        e.moved(1, 200.0, 60.0);
        let hard = e.pad().lt;
        assert!(light >= 0.3 && hard > 0.9 && hard <= 1.0 && hard > light);
        e.down(2, 800.0, 40.0, 0);
        assert!(e.pad().rt > 0.5);
    }

    #[test]
    fn thumb_rolls_between_buttons() {
        let mut e = eng();
        let (ax, ay) = centre_of(&e, "a");
        let (bx, by) = centre_of(&e, "b");
        e.down(1, ax, ay, 0);
        e.moved(1, bx, by);
        assert_eq!(e.pad().bits, B);
        e.moved(1, 500.0, 560.0);
        assert_eq!(e.pad().bits, 0);
        e.moved(1, ax, ay);
        assert_eq!(e.pad().bits, A);
    }

    #[test]
    fn empty_space_does_nothing_and_dirty_flag_works() {
        let mut e = eng();
        assert!(e.take_dirty());
        assert!(!e.take_dirty());
        e.down(1, 500.0, 330.0, 0);
        assert_eq!(e.pad(), Pad::default());
        assert!(!e.take_dirty());
        let (x, y) = centre_of(&e, "a");
        e.down(2, x, y, 0);
        assert!(e.take_dirty());
    }

    #[test]
    fn cancel_releases_everything() {
        let mut e = eng();
        let (x, y) = centre_of(&e, "a");
        e.down(1, x, y, 0);
        e.cancel_all();
        assert_eq!(e.pad().bits, 0);
    }
}
