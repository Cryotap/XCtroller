//! XCtroller core. Pad state, touch handling, Xbox-style HID reports and the Wi-Fi packet live
//! here; Kotlin only draws the controller and talks to Android's Bluetooth and network APIs.

pub mod engine;
pub mod layout;
pub mod packet;
pub mod pad;
pub mod report;
pub mod sg;

mod jni_api;
