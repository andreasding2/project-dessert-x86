# PC Cast — cast the laptop screen to a phone, control it by touch — design

Date: 2026-12-31
Status: draft, awaiting owner approval
Scope: Project Dessert x86 (Android 17 on x86 laptops) + a sideloaded Android phone app

## Intent / why

App Cast already streams the **phone's** apps onto the Dessert **laptop**. The owner
wants the **reverse**: mirror the Dessert laptop's screen onto an Android phone and
let the phone drive the laptop by touch — a remote control you hold in your hand.

This is interoperability between two devices the owner controls, over their own LAN.
It ships no Google binary, key, or server, and targets nothing third-party.

## Goals

- Laptop app **PC Cast**: capture the screen (MediaProjection), H.264-encode it, serve
  the stream over the LAN, show a short connect code + QR, and **inject** the touches
  the phone sends back as real input on the laptop.
- Phone app **Dessert Cast**: a standalone, **unprivileged** sideloaded APK — scan the
  code/QR, connect over the LAN, decode and display the stream, and send taps/swipes
  back.
- Both build Gradle-free (the `updater-app/` toolchain) and are signed with the Dessert
  app key in `~/.config/dessert86`.
- Tests cover the wire protocol (framing, pairing handshake) and the coordinate/injection
  math as plain Java, with no device in the loop.
- Lands as its own branch + PR. The owner decides any publish.

## Non-goals (this round)

- **Audio.** One-way audio is off for v1; mirror + touch control is the core. The frame
  protocol leaves room to add an audio stream later.
- **Internet / cloud / relay.** LAN only. No pairing server, no account, no NAT traversal.
- **Multi-client.** One phone controls one laptop at a time.
- **A generic protocol.** This is our own two branded apps, not a VNC/RDP/Miracast server
  others can connect to.

## Anti-goals (deliberately refused)

- **Miracast** — mirror-only, no control path back, and tied to Wi-Fi Direct. Rejected:
  it can't carry touch back.
- **VNC / scrcpy** — scrcpy is the wrong direction (phone→PC) and a generic desktop
  client; VNC means a generic client and server with no Dessert branding or pairing. We
  want our own pair so the connect flow, the icons, and the security model are ours.
- **Running as a system/platform-signed app to call `InputManager.injectInputEvent`** —
  that needs the platform signature (`INJECT_EVENTS` is `signature`-protection). Our apps
  are signed with the Dessert app key, not Google's platform key, so that call is refused.
  We use the root path instead (below).

## Approach

Two apps plus one small privileged helper, all on the LAN.

### 1. Laptop "PC Cast" app (on Dessert / Android x86)

- **Capture:** `MediaProjection` → `VirtualDisplay` → `MediaCodec` AVC encoder → a
  stream of Annex-B H.264 NAL units. A MediaProjection consent dialog appears the first
  time; the app remembers the grant where the platform allows it.
- **Serve:** a plain `ServerSocket` on the LAN (fixed-ish port, e.g. 8787). On connect:
  a short pairing handshake (see Protocol), then length-prefixed frames: config (SPS/PPS)
  once, then encoded frames with a presentation timestamp.
- **Pairing UI:** show a 6-digit connect code and a QR encoding
  `dessertcast://<ip>:<port>?c=<code>` so the phone can scan instead of typing. QR is
  drawn by our own code (no library).
- **Receive touches & inject:** the phone sends normalized touch events
  (`down/move/up`, x,y in 0..1, pointer id). The app maps them to laptop display pixels
  and injects them. **Injection runs root-side**, not in the app: the app writes injection
  commands to a local unix socket owned by a privileged helper.

### 2. Privileged input helper (root, on the laptop)

- A tiny `app_process` dex helper (the `phonehub-tool/` pattern: a plain `classes.dex`
  jar on `CLASSPATH`, run by `app_process` as root from the existing boot root service),
  **or** a small static C `uinput` writer — builder picks whichever is simpler to ship.
- It opens **`/dev/uinput`**, registers a virtual multi-touch (or absolute pointer)
  device sized to the laptop panel, and replays `down/move/up` as `EV_ABS`/`EV_SYN`
  events. This is the AGENTS-approved privileged path.
- The app↔helper channel is a unix domain socket with a path only root + the app's uid
  can reach; the helper accepts only the documented injection opcodes (no arbitrary
  input), so a compromised app can at most move the pointer, which the phone already can.
- Started by the same boot plumbing that installs the app (`usb/install.sh` FILES →
  `usb/hook.sh` boot service → `pm install` + root service). The helper is launched like
  the existing root services; it needs a `seclabel` on its init `exec`/`service`
  (AGENTS.md trap).

### 3. Phone "Dessert Cast" app (standalone APK, unprivileged, no root)

- Scan the QR (or type ip+code), open the socket, do the handshake.
- Decode with `MediaCodec` AVC decoder onto a `SurfaceView`; keep latency low (small/no
  buffering, decode-and-present).
- Capture touches on the surface, normalize to 0..1, send `down/move/up` back on the same
  connection.
- No special permissions beyond `INTERNET` (+ `CAMERA` only if we scan the QR with the
  camera; a type-the-code fallback avoids even that).

### Protocol (one TCP connection, both directions)

- **Handshake:** phone sends magic + protocol version + the 6-digit code; laptop verifies
  the code, replies accept/reject + display width/height + encoder config. Wrong code →
  drop. (v1 is LAN-trust + code; a later version can wrap it in TLS/Noise — left to the
  builder as a noted follow-up, not v1.)
- **Downstream (laptop→phone):** `[u8 type][u32 len][payload]`. Types: `CONFIG`
  (SPS/PPS), `FRAME` (`[u64 ptsUs][keyframe flag][AVC data]`).
- **Upstream (phone→laptop):** `[u8 type][payload]`. Type `TOUCH`:
  `[u8 action][u8 pointerId][u16 x‰][u16 y‰]` (x,y as per-mille of width/height, so the
  framing is resolution-independent and the laptop maps to pixels). Room for `KEY`,
  `SCROLL`, `AUDIO` types later.

### What's tested without hardware (the done bar for tests)

Pure-Java tests in the `updater-app/test` + `tools/test_*.sh` style:

- **Protocol codec:** encode→decode round-trips frame headers, handshake, and touch
  packets; rejects a bad magic / wrong code / truncated frame.
- **Coordinate mapping:** per-mille touch ↔ pixel mapping is exact at the corners and the
  centre for several display sizes, clamps out-of-range, and preserves pointer ids across
  a down/move/up gesture.
- **uinput event sequence:** the helper, given a gesture, emits the correct ordered
  `EV_ABS`/`EV_KEY(BTN_TOUCH)`/`EV_SYN` stream (tested against an in-memory fake fd, not
  a real `/dev/uinput`).

The encode/decode/display path itself needs two real devices and is part of the on-device
smoke test before merge, not the unit tests.

## Constraints

- **Input-injection privilege.** Platform-signed injection is out (we don't hold the key).
  Root + `/dev/uinput` is the path, kept behind a minimal-opcode helper. (AGENTS.md: init
  `exec`/`service` needs a `seclabel`; always test with SELinux blocking on, per the
  project's standing rule.)
- **LAN pairing/security.** v1 trusts the LAN plus a one-time code. No credentials or
  personal data cross the wire; the code gates the connection. Phone logs and any pairing
  secrets are never committed (AGENTS.md).
- **Latency.** Target a usable remote: low-latency encoder settings (short GOP, no B-frames,
  realtime bitrate), present-on-decode on the phone. Numbers come from the on-device test.
- **Distribution.** The phone app is sideloaded, shared the way the Xposed module is (a
  signed APK, not Play Store). The laptop app ships inside the Dessert image like the
  Updater.
- **No Gradle / no libraries.** javac + aapt2 + d8 + zipalign + apksigner, per
  `updater-app/build.sh`. QR and protocol are hand-rolled.

## App icons (owner's icon sheet)

- **Laptop PC Cast:** the **donut gear** — pink-frosted doughnut shaped like a gear, with
  sprinkles (option 4), from `/home/david/.claude/uploads/.../aa5d4928-image.png`.
- **Phone Dessert Cast:** option 3's laptop shape with the donut gear on its screen (gear
  instead of the cupcake).
- Icons become adaptive-icon vector/raster resources in each app's `res/`, matching the
  Updater's `mipmap-anydpi-v26` setup.

## What's left to the builder

- Choose the helper form (app_process dex vs. static C `uinput`) and wire its init service
  with a correct `seclabel`.
- Exact encoder/decoder tuning for latency; whether to remember the MediaProjection grant.
- QR encode/decode implementation (or type-the-code only for v1 if the camera path is
  heavy).
- Where the laptop app lands in the image build and its boot service, mirroring the Updater.
- The branded pairing/connect UI (Material 3, like the rest of Dessert).
- Noted follow-ups (not v1): TLS/Noise over the connection, audio stream, keyboard/scroll.

## Done =

Both apps build and are signed; this doc + a plan exist and were okayed; the laptop app
streams its screen and injects the phone's touches; the phone app displays and controls;
tests cover the protocol and injection logic; it's on a branch with a PR. The owner
decides publishing.
