# XCtroller

Your phone as an Xbox controller. Rust core + a thin Kotlin shell. No Android Studio, not a PWA,
no third-party libraries in the APK (same build as Latch / RustBrowser).

## What it does
- Pick **Xbox One** or **Xbox Series X** (black). The full-screen controller is drawn for that model and
  scaled to fit the screen: the One has a cross d-pad and no Share button, the Series X has the dished
  d-pad, textured grips and a **Share** button.
- Everything works with many fingers at once:
  - **A B X Y, LB, RB, View, Menu, Xbox (guide), Share** – tap. Roll a thumb across A/B/X/Y to switch.
  - **D-pad** – 8 directions from where you press, slide to change direction.
  - **LT / RT** – analogue: press near the top for a light pull, slide down for a full pull.
  - **Left / right stick** – put a finger down anywhere on the stick and drag (it follows relative to where you landed).
    A quick tap on a stick clicks it (L3 / R3).
- Haptic tap on every press (switch in the app).

## Three ways to connect
1. **Bluetooth** – the phone becomes a Bluetooth HID gamepad with the same report layout as the Xbox
   wireless controller (16-bit sticks, 10-bit triggers, hat switch, 15 buttons + Share). Works with
   Windows/macOS/Linux, Android, iPhone/iPad, Xbox Cloud Gaming in a browser, emulators, Steam.
   Tap **Start gamepad and make discoverable**, then pair from the other device (or tap a paired device in the app).
2. **Wi-Fi to PC** – for an Xbox One / Series X console (see below). Sends small UDP packets to the
   bridge in `bridge/`.

### Console mode (experimental): navigate an Xbox with no PC
The phone talks straight to the console over Wi-Fi using the console's built-in remote control
(the SmartGlass protocol on UDP 5050, encrypted, anonymous, no Microsoft sign-in). It is meant for menu navigation:
D-pad, A/B/X/Y, bumpers, View, Menu, Xbox button and triggers are sent; the left stick also presses the D-pad (menus ignore stick movement).
1. On the Xbox: Settings > Devices & connections > Remote features > Xbox app preferences, enable remote
   features and choose **Allow connections from any device**.
2. In XCtroller choose **Console**. It scans the Wi-Fi for Xbox consoles (tap **Scan for Xbox consoles** to repeat); tap yours in the list.
   If it isn't listed (some routers block broadcasts), type the IP from Settings > General > Network settings > Advanced settings and tap **Connect to console**.
3. Tap **Open controller**.
The app shows a plain-English message for each failure (no answer, refused, anonymous connections off...).
It was written from the public protocol notes and has not been tried against a real console yet; if it
doesn't connect, the on-screen message says which step stopped. The Rust part (`src/sg.rs`) builds the
packets and is unit tested; Kotlin (`Console.kt`) does the encryption and networking.

### Why a console needs the PC bridge for games
Xbox One and Xbox Series X|S have **no Bluetooth** for controllers: they only talk Xbox Wireless to
Microsoft-licensed controllers (or USB with Microsoft authentication). An Android phone can't pair with
them directly, whatever the app does. The route that works is Xbox **Remote Play**:
1. On the console: Settings > Devices & connections > Remote features > enable remote features
   (Power mode: Sleep so it can be woken).
2. On a Windows PC: install the **Xbox app**, sign in, and start **Remote Play** to your console.
3. On the same PC install [ViGEmBus](https://github.com/nefarius/ViGEmBus/releases) and run
   `pip install vgamepad`, then `python bridge/xctroller_bridge.py`. It prints the PC's address.
4. In XCtroller choose **Wi-Fi to PC**, type that address, tap **Connect**, then **Open controller**.
   The Xbox app sees a normal Xbox controller and passes it to the console.
Phone and PC must be on the same network (no guest Wi-Fi / client isolation). Allow Python through
the Windows firewall (UDP 38517). `python bridge/xctroller_bridge.py --self-test` checks the packet format.

## Build without Android Studio
1. Push this folder to a GitHub repo.
2. The **Build APK** workflow runs the Rust tests and uploads `XCtroller-apk` and `XCtroller-aab`.
3. Install the APK. For your own signing key add secrets KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD.
   (Without them the committed `android/xctroller-release.jks` is used, so builds install over each other.)
Bump `versionName` / `appVersionCode` in `android/app/build.gradle.kts` on every update.

## Layout
- `src/` Rust core: `pad` (state), `layout` (where every control is; shared by hit-testing and drawing),
  `engine` (multi-touch to pad state), `report` (Bluetooth HID descriptor and report), `packet` (Wi-Fi packet),
  `sg` (console remote-control packets),
  `jni_api` (JNI). `cargo test --lib` runs 37 tests.
- `android/` Kotlin shell: `MainActivity` (console, connection), `PadActivity` (full-screen pad),
  `ControllerView` (drawing + touch), `Link` (Bluetooth HID device and UDP), `Console` (console remote control), `Prefs`, `Ui`, `Native`.
- `bridge/` Windows receiver (Python + vgamepad).

## Limits
- Android's Bluetooth HID device mode is not offered by every phone maker; if yours doesn't, the app says so and Wi-Fi mode still works.
- Android can't set the Bluetooth vendor/product ID, so hosts see a generic gamepad named XCtroller rather than a Microsoft controller; games that expect Xbox buttons still get the standard layout.
- Xbox rumble is not passed back to the phone in v0.1.
