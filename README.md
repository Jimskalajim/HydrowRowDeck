# RowDeck — Native Android Rowing Performance Console

An ultra-lean, native Android (Kotlin Views) rowing dashboard, game suite, and launcher built for **rooted Android 10 electromagnetic rowing consoles** (`foenix_h`, 22" 1080p touchscreen, 1.9 GB RAM). RowDeck talks directly to the electromagnetic brake controller over `/dev/ttyS1`—no Jetpack Compose overhead, no AccessibilityService scraping, and no virtual display lag.

> **Supported Hardware:** Designed specifically for **rooted** 22" Android 10 (`foenix_h`) serial-bus electromagnetic rowing consoles running **Magisk**. Stock/unrooted consoles cannot install third-party launchers or write to `/dev/ttyS1`.

## Quick Install (Freshly Rooted Console — No Coding Required)

All **6 rowing games**, **interval workouts & circuits**, **Stroke IQ**, **BLE Heart Rate**, **Calibration Tuner**, **5 scenic wallpapers**, and **Ghost HUD** are built right into a single `RowDeck.apk`.

### Option A: Install Directly on the Console (No PC, No Cable, No ADB!)

1. Open any browser on your rooted Android 10 console and go to:
   **[Latest RowDeck Release](https://github.com/Jimskalajim/RowDeck/releases/latest)**
2. Tap the latest **`RowDeck-v*.apk`** to download and install it.
3. Launch **RowDeck**, tap **GRANT** when Magisk prompts for Superuser access, and tap **`⚡ RUN 1-TAP CONSOLE SETUP`**:
   - Automatically grants Ghost HUD overlay & BLE Heart Rate permissions
   - Installs the standalone `/data/adb/service.d/99-rowdeck-serial.sh` boot script (`921600 8N1 raw`)
   - Sets RowDeck as your default Home launcher (reversible anytime in 1 tap)
4. *(Optional, right inside the same screen)* Tap **`▶️ Install SmartTube`** for ad-free Video Workouts & Scenic Rows, and **`🛍️ Install Aurora Store`** to install Netflix, Prime Video, Disney+, Paramount+, Plex, or Brave directly from the touchscreen.
5. Future updates take 1 tap via **Rower & Settings → `⬇️ Check for Updates`** (preserves all profiles, workouts, and calibration).

### Option B: 1-Click Installer from Mac, Linux, or Windows (USB or Wireless ADB)

Connect your console over USB or Wireless ADB (`adb connect <CONSOLE_IP>:5555`) and run:

- **macOS / Linux:**
  ```bash
  ./extras/setup-fresh-rower.sh
  ```
- **Windows:**
  ```bat
  extras\setup-fresh-rower.bat
  ```

Both scripts automatically download the latest signed release APK from GitHub Releases (or use a local APK if provided), install RowDeck preserving existing user data, grant permissions, install the `/dev/ttyS1` boot script, and launch RowDeck.

## Features

- **Direct Serial Telemetry (`di2`/`ds2` & Legacy `Di`/`Ds`) & Verified Drag Control (`50–300`):** Auto-probes `/dev/ttyS1`, `/dev/ttyMT1`, and fallback ports at `921600 8N1 raw` (falling back to Magisk `su` only when SELinux blocks direct access). Verifies `Cl <drag>` writes with `Ql` → `rl <N>` echo, supports older integer `Di`/`Ds` firmware via a flywheel deceleration model, rejects corrupt/spike frames, survives mid-row distance resets, derives split-consistent watts/calories, and includes **Raw Serial Record & 1x Replay**.
- **🥁 River Drum (Cadence Rhythm Journey):** Native-inspired cedar & rawhide drum rhythm game with 4 scenic stages (*Stillwater Dawn*, *Redrock Canyon*, *Moonlit Rapids*, and *Thunder Falls* with optional Advanced Dynamic Drag), **5 / 15 / 30 min or Open-Ended** sessions, an interactive 3-step live-pull tutorial, twin merging pace/player curved bars, 1-minute whole-number Auto-Sync, clean single-beat procedural rawhide drum audio, and **automatic Bluetooth Earbuds audio-latency sync (`🎧 BT 220ms`)**.
- **🎛️ Rower Calibration & Live Curve Tuner:** Dedicated widescreen live oscilloscope under **Rower & Settings** that strips out the ~20 cm `0 N` one-way clutch freewheel dead-zone at the catch so your real leg-drive force curve, **Catch Slip (`cm`)**, **Engaged Length (`m`)**, and **Catch RFD** read accurately. Includes a guided **5-stroke full-range calibration**, tunable **Clutch Threshold (`5–40 N`)** and **Ideal Peak Target (`28–50%`)**, an **Engaged vs. Calibrated Full Slide** scale toggle, and a **🥁 Test Drum + Visual Flash** Bluetooth earbuds sync tuner.
- **🎓 Stroke Coach (Form Lab):** Full-screen interactive rowing technique studio featuring a giant live **Force Curve** overlaid on an ideal haystack corridor, trailing 3-stroke ghost curves, `CATCH / LEGS / CORE / ARMS` phase bands, an animated **`1:2` Rhythm Glide Pacer**, 5 guided drills, clean-stroke streak counter, and toggleable coaching tips.
- **📊 Stroke IQ (0–1,000 Performance Index) & Pro Heart Rate Analytics:** Real-time and rolling 30-day **Precision**, **Power** (best 7 consecutive strokes), and **Endurance** (best continuous 5-minute output) normalized by optional per-profile **Age, Sex, and Weight**, rendered in a widescreen 2-column Mission Complete summary with post-row **Coaching Insights**. With a paired BLE heart rate monitor, unlocks age-calibrated `Z1–Z5` zones, session-average **Watts/Beat (`W/bpm`)**, **Cardiac Drift %**, **TRIMP Load**, **BLE RR-interval HRV (RMSSD)**, and **Keytel HR-adjusted calories**.
- **🌅 Aurora Chase & Classic Rowing Games:** Atmospheric twilight side-scroller with evolving craft, handle-synced oars, dynamic drag, and adaptive audio—alongside **3D Rocket Fighter Chase**, **Vertical Rocket Race**, **Scenic Water Pace**, **🎓 Stroke Coach**, and **🥁 River Drum**.
- **Choose Goal → Choose Background (+ Start on First Pull):** Pair any distance, time, `Just Row`, or interval circuit with either a rowing game or any installed streaming app; streaming launches show `⚡ PULL TO START` on the floating Ghost HUD and automatically start the clock on your first handle pull.
- **Interactive Drag Controller & Auto-Drag Interval Circuits:** Tap **`DRAG (TAP)`** for `50–300` resistance control, or run auto-drag circuits (*HIIT Sprints*, *Pyramid Power*, *Tabata Blast*, *Steady Build*, *Techno HIIT 45/15*) plus ad-free SmartTube **Video Workouts** (*RowBeats 20/40*, *RowBeats Onslaught*, *Tech House 60/20*, and 4K *Maligne Lake Just Row*).
- **Bluetooth LE Heart Rate Monitor (`0x180D`) & Apple Watch Support:** Scan and pair standard BLE chest straps, armbands, Garmin Broadcast, or Apple Watch (via HeartCast/Echo) with auto-reconnect.
- **Full-Screen Streaming + Translucent Ghost HUD Overlay:** Automatically surfaces installed streaming apps (Netflix, Prime Video, Disney+, Paramount+, SmartTube, YouTube, Plex, Brave, Aurora Store) with real app icons, a translucent Ghost HUD overlay, and a 1-tap **`✕ CLOSE & HOME`** button.
- **Family Profiles, 5 Scenic Wallpapers, Wireless ADB & 2-Stage Hardware-Backlight Sleep:** Wakes into a translucent **Who's Rowing?** profile picker over 5 bundled 1080p water photographs (or custom photos), includes a built-in **📡 Wireless ADB** toggle (`port 5555`), dims to a drifting ambient clock at 5 min idle, and cuts hardware LCD backlight brightness to `0` at 15 min idle with instant tap-or-handle-pull wake.

## Verified Serial Protocol (`/dev/ttyS1`)

- **Port:** `/dev/ttyS1` (symlinked at `/dev/ttyMT1`)
- **Settings:** `921600` baud, `8N1`, raw mode, `<LF><CR>` (`\n\r`) terminated ASCII
- **Rower → Tablet (RX):**
  - `di2 <deltaMeters> <handleForce> <driveWatts> <handlePosM> <sampleIdx>` (~120 Hz live telemetry)
  - `ds2 <catchPosM> <finishPosM> <strokeDistM> <strokeAvgWatts> <startIdx> <endIdx> <strokeCount>` (per-stroke summary)
  - `dd <dragFactor> <val2> <val3>` (measured flywheel deceleration drag on coast-down)
  - `rl <drag>` (confirmation echo after `Cl <drag>`)
- **Tablet → Rower (TX):**
  - `Cl <drag>\n\r` → `rl <drag>` (set electromagnetic drag, e.g. `Cl 104` for standard water feel)
  - `Cv\n\r` → firmware/hardware version
  - `Ch\n\r` → board health / temperatures / bus voltage
  - `Cs\n\r` / `Cm 0\n\r` → start / stop continuous telemetry

## Building from Source

```bash
./gradlew assembleDebug    # Debug build
./gradlew assembleRelease  # Release build (uses local.properties keystore if configured, else debug key)
```

*(Optional)* Generate the custom 1920×1080 **RowDeck** Android boot animation on macOS using `extras/bootanimation/build_rowdeck_bootanim.swift` and install it systemlessly via a Magisk module at `/data/adb/modules/rowdeck-bootanim/system/media/bootanimation.zip`.

## Notes

- Requires a rooted Android 10 console with Magisk (`su`) for serial writes (if SELinux blocks direct app writes to `/dev/ttyS1`), in-app updates, hardware backlight sleep, and force-stopping streaming apps on return.
- **Disclaimer:** RowDeck is an independent, unofficial open-source project and is not affiliated with, endorsed by, or sponsored by any rowing machine manufacturer. Modifying hardware and sending raw serial commands is at your own risk; RowDeck clamps all drag writes to the `50–300` range.

## Photography Credits

Bundled static water backdrops (`app/src/main/res/drawable-nodpi/wp_*.jpg`) are sourced from Wikimedia Commons Featured Pictures under Creative Commons licenses:
- **Alpine Lake Sunrise** (`wp_alpine.jpg`) — Sergey Pesterev (CC BY-SA 4.0)
- **Turquoise Lagoon** (`wp_lagoon.jpg`) — Vyacheslav Argenberg (CC BY 4.0)
- **Golden Hour River** (`wp_river.jpg`) — Basile Morin (CC BY-SA 4.0)
- **Ocean Sunset Horizon** (`wp_sunset.jpg`) — Alvesgaspar (CC BY-SA)
- **Misty Forest Lake** (`wp_mist_lake.jpg`) — Wikimedia Commons Featured Picture (Stow Lake)

## License

MIT — see [LICENSE](LICENSE).
