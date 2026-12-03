//! Where everything sits on the controller picture. One coordinate space (1000 x 600, y down)
//! is shared by touch hit-testing here and by drawing in Kotlin, which scales it to fit the screen.

use crate::pad::*;

pub const W: f32 = 1000.0;
pub const H: f32 = 600.0;

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Model {
    One,
    Series,
}

impl Model {
    pub fn from_i32(v: i32) -> Model {
        if v == 0 { Model::One } else { Model::Series }
    }
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Side {
    L,
    R,
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Kind {
    Btn(u16),
    Dpad,
    Stick(Side),
    Trig(Side),
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Shape {
    /// centre x, centre y, touch radius, drawn radius
    Circle(f32, f32, f32, f32),
    /// x, y, width, height
    Rect(f32, f32, f32, f32),
}

#[derive(Clone, Copy, Debug)]
pub struct Control {
    pub id: &'static str,
    pub kind: Kind,
    pub shape: Shape,
}

impl Control {
    pub fn centre(&self) -> (f32, f32) {
        match self.shape {
            Shape::Circle(x, y, _, _) => (x, y),
            Shape::Rect(x, y, w, h) => (x + w / 2.0, y + h / 2.0),
        }
    }

    /// 0 = dead centre ... 1 = edge, or None when the point is outside.
    pub fn score(&self, px: f32, py: f32) -> Option<f32> {
        match self.shape {
            Shape::Circle(x, y, r, _) => {
                let d = ((px - x).powi(2) + (py - y).powi(2)).sqrt() / r;
                if d <= 1.0 { Some(d) } else { None }
            }
            Shape::Rect(x, y, w, h) => {
                if px >= x && px <= x + w && py >= y && py <= y + h { Some(0.5) } else { None }
            }
        }
    }
}

pub fn controls(model: Model) -> Vec<Control> {
    use Kind::*;
    use Shape::*;
    use Side::*;
    let mut v = vec![
        Control { id: "lt", kind: Trig(L), shape: Rect(120.0, 4.0, 190.0, 64.0) },
        Control { id: "rt", kind: Trig(R), shape: Rect(690.0, 4.0, 190.0, 64.0) },
        Control { id: "lb", kind: Btn(LB), shape: Rect(70.0, 70.0, 270.0, 56.0) },
        Control { id: "rb", kind: Btn(RB), shape: Rect(660.0, 70.0, 270.0, 56.0) },
        Control { id: "ls", kind: Stick(L), shape: Circle(235.0, 235.0, 100.0, 58.0) },
        Control { id: "rs", kind: Stick(R), shape: Circle(615.0, 385.0, 100.0, 58.0) },
        Control { id: "dpad", kind: Dpad, shape: Circle(385.0, 392.0, 102.0, 76.0) },
        Control { id: "y", kind: Btn(Y), shape: Circle(765.0, 172.0, 46.0, 34.0) },
        Control { id: "a", kind: Btn(A), shape: Circle(765.0, 298.0, 46.0, 34.0) },
        Control { id: "x", kind: Btn(X), shape: Circle(702.0, 235.0, 46.0, 34.0) },
        Control { id: "b", kind: Btn(B), shape: Circle(828.0, 235.0, 46.0, 34.0) },
        Control { id: "view", kind: Btn(VIEW), shape: Circle(432.0, 222.0, 32.0, 18.0) },
        Control { id: "menu", kind: Btn(MENU), shape: Circle(568.0, 222.0, 32.0, 18.0) },
        Control { id: "xbox", kind: Btn(XBOX), shape: Circle(500.0, 158.0, 44.0, 30.0) },
    ];
    if model == Model::Series {
        v.push(Control { id: "share", kind: Btn(SHARE), shape: Circle(500.0, 245.0, 28.0, 14.0) });
    }
    v
}

/// The controller body as an SVG-style path (absolute M, C, L, Z only), mirrored left to right.
pub fn body(model: Model) -> String {
    // Right half, from the top centre clockwise down to the bottom centre.
    // Each entry is a cubic: control 1, control 2, end point.
    let (start, segs): ((f32, f32), [[f32; 6]; 4]) = match model {
        Model::Series => (
            (500.0, 112.0),
            [
                [600.0, 112.0, 700.0, 102.0, 800.0, 108.0],
                [890.0, 114.0, 940.0, 175.0, 953.0, 285.0],
                [967.0, 400.0, 972.0, 495.0, 930.0, 552.0],
                [895.0, 600.0, 828.0, 596.0, 800.0, 540.0],
            ],
        ),
        Model::One => (
            (500.0, 116.0),
            [
                [610.0, 116.0, 715.0, 104.0, 805.0, 108.0],
                [895.0, 112.0, 945.0, 170.0, 958.0, 280.0],
                [972.0, 395.0, 975.0, 490.0, 936.0, 550.0],
                [900.0, 602.0, 826.0, 598.0, 796.0, 538.0],
            ],
        ),
    };
    // After the grip the outline climbs back to the bottom centre.
    let tail: [f32; 6] = match model {
        Model::Series => [765.0, 478.0, 700.0, 492.0, 500.0, 492.0],
        Model::One => [760.0, 476.0, 690.0, 498.0, 500.0, 498.0],
    };
    let mut pts: Vec<((f32, f32), [f32; 6])> = Vec::new();
    let mut cur = start;
    for s in segs.iter().chain(std::iter::once(&tail)) {
        pts.push((cur, *s));
        cur = (s[4], s[5]);
    }
    let mut d = format!("M {:.0} {:.0}", start.0, start.1);
    for (_, s) in &pts {
        d += &format!(" C {:.0} {:.0} {:.0} {:.0} {:.0} {:.0}", s[0], s[1], s[2], s[3], s[4], s[5]);
    }
    // Mirror: walk the cubics backwards with their control points swapped.
    for (p0, s) in pts.iter().rev() {
        d += &format!(
            " C {:.0} {:.0} {:.0} {:.0} {:.0} {:.0}",
            W - s[2], s[3], W - s[0], s[1], W - p0.0, p0.1
        );
    }
    d += " Z";
    d
}

/// Text form for Kotlin: one line per item, tab separated.
///   body<TAB>path
///   ctl<TAB>id<TAB>kind<TAB>C|R<TAB>a<TAB>b<TAB>c<TAB>d
pub fn describe(model: Model) -> String {
    let mut s = format!("body\t{}\n", body(model));
    for c in controls(model) {
        let kind = match c.kind {
            Kind::Btn(_) => "btn",
            Kind::Dpad => "dpad",
            Kind::Stick(_) => "stick",
            Kind::Trig(_) => "trig",
        };
        match c.shape {
            Shape::Circle(x, y, r, vr) => s += &format!("ctl\t{}\t{}\tC\t{}\t{}\t{}\t{}\n", c.id, kind, x, y, r, vr),
            Shape::Rect(x, y, w, h) => s += &format!("ctl\t{}\t{}\tR\t{}\t{}\t{}\t{}\n", c.id, kind, x, y, w, h),
        }
    }
    s
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn series_has_share_one_does_not() {
        assert!(controls(Model::Series).iter().any(|c| c.id == "share"));
        assert!(!controls(Model::One).iter().any(|c| c.id == "share"));
    }

    #[test]
    fn everything_fits_the_canvas() {
        for m in [Model::One, Model::Series] {
            for c in controls(m) {
                let (x, y) = c.centre();
                assert!(x > 0.0 && x < W && y > 0.0 && y < H, "{} off canvas", c.id);
            }
        }
    }

    #[test]
    fn body_is_closed_and_symmetric() {
        let d = body(Model::Series);
        assert!(d.starts_with("M 500 112") && d.ends_with("Z"));
        assert_eq!(d.matches(" C ").count(), 10);
    }

    #[test]
    fn description_has_every_control() {
        let t = describe(Model::Series);
        assert_eq!(t.lines().filter(|l| l.starts_with("ctl")).count(), controls(Model::Series).len());
        assert!(t.starts_with("body\tM"));
    }
}
