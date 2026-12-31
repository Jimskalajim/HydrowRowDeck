# RowDeck — Native Android Rowing Performance Console

An ultra-lean, native Android (Kotlin Views) rowing dashboard and launcher built for rooted Android 10 serial-bus magnetic rowing consoles (`foenix_h`, Android 10 / 1.9 GB RAM). RowDeck talks directly to the electromagnetic brake controller over `/dev/ttyS1`—no Jetpack Compose overhead, no AccessibilityService scraping, and no virtual display lag.

## Features

- **Direct Serial Telemetry (`di2`/`ds2` & Legacy `Di`/`Ds`) & Verified Drag Control (`50–300`):** Auto-probes `/dev/ttyS1`, `/dev/ttyMT1`, and fallback ports at `921600 8N1 raw` (falling back to Magisk `su` only when SELinux blocks direct access). Verifies `Cl <drag>` writes with `Ql` → `rl <N>` echo, supports older integer `Di`/`Ds` firmware via a flywheel deceleration model, rejects corrupt/spike frames, survives mid-row distance resets, holds peak drive watts through recovery, and includes **Raw Serial Record & 1x Replay** for off-rower testing.
- **🎓 Stroke Coach (Form Lab):** Full-screen interactive rowing technique studio featuring a giant live **Force Curve** overlaid on a shaded green ideal haystack corridor, trailing 3-stroke ghost curves, `CATCH / LEGS / CORE / ARMS` phase bands, an animated **`1:2` Rhythm Glide Pacer** synced to live handle motion, 5 guided drills (*Free Coach*, *Catch Connect*, *Haystack*, *1:2 Rhythm*, *Legs-First*), clean-stroke streak counter, toggleable big on-screen coaching tips, and gentle mutable harmonic chimes.
- **📊 Stroke IQ (0–1,000 Performance Index) & Pro Heart Rate Analytics:** Real-time and rolling 30-day **Precision**, **Power** (best 7 consecutive strokes), and **Endurance** (best continuous 5-minute output) scores normalized by optional per-profile **Age, Sex, and Weight**, rendered in a 3-arc radial ring with post-row **Coaching Insights**. When a BLE heart rate monitor is paired, unlocks age-calibrated `Z1–Z5` zones, stacked time-in-zone bar, **Watts/Beat (`W/bpm`)** efficiency, **Cardiac Drift %**, **TRIMP Load**, **BLE RR-interval HRV (RMSSD)**, and **Keytel HR-adjusted calories**—visible both in the right-hand **Active Row IQ Drawer** and directly underneath Yesterday & Average in the floating **Ghost HUD**.
- **🌅 Aurora Chase & Rowing Games:** Atmospheric twilight side-scroller with evolving craft, handle-synced oars/hull elevation, dynamic drag, HIIT boss escalation, and synthesized adaptive audio—alongside **3D Rocket Fighter Chase**, **Vertical Rocket Race**, **Scenic Water Pace**, and **🎓 Stroke Coach**.
- **Choose Goal → Choose Background (+ Start on First Pull):** Pair any distance, time, `Just Row`, or non-video interval circuit with either a rowing game or any installed streaming app; streaming launches show `⚡ PULL TO START` on the floating Ghost HUD and automatically start the clock on your first handle pull.
- **Interactive Drag Controller:** Tap the **`DRAG (TAP)`** card for a `50–300` resistance slider, `-10 / -5 / +5 / +10` fine-tune buttons, and one-tap presets (`70 Light`, `104 Water`, `150 Firm`, `220 Heavy`, `300 Max`).
- **Circuit & Interval Trainer with Auto-Drag + Light / Med / Heavy Scaling:**
  - **HIIT Sprints (12 min)** — 6× (45s Sprint / 60s Recover)
  - **Pyramid Power (14 min)** — 1-2-3-2-1 min ladder
  - **Tabata Blast (8 min)** — 8× (20s All-Out / 10s Float)
  - **Steady Build (15 min)** — Base → Tempo → Final Push
  - **Techno HIIT 45/15 (20 min)** — 20× (45s Drop / 15s Breathe), synced 1:1 with 20-minute 45/15 EDM/Techno timer mixes
  - **🎬 RowBeats 20/40 (Video, 33 min)** — 1-tap ad-free SmartTube launch skipping straight to warmup (`2:01`) with 27× (20s Blast / 40s Cruise) + auto-drag and a **`⏱ SYNC NOW`** button on the floating Ghost HUD
  - **🎬 RowBeats Onslaught (Video, 23 min)** — 1-tap ad-free SmartTube launch skipping to warmup (`1:52`) + 15× (40s Push / 20s Glide) + auto-drag
  - **🎬 Tech House 60/20 (Video, 20 min)** — 1-tap ad-free SmartTube launch (`0:00`) + 15× (60s Drive / 20s Float) + auto-drag
  - Automatically shifts electromagnetic drag on every phase transition and restores your base drag when the workout ends.
- **Scenic 1-Tap Just Row (`Maligne Lake`, 60 min):** Choosing **Just Row** under `GOAL` automatically starts your session and launches a 60-minute, no-talking 4K scenic row across Maligne Lake in SmartTube (skipping straight to the water at `0:10`) with your floating Ghost HUD and live heart rate overlaid.
- **Projectivy-Style Personal Launcher & Wake-Up Profile Picker:** Wakes into a translucent dark-glass **Who's Rowing?** profile picker after configurable idle time (default 20 min) and opens each rower's personal start page with 5 horizontally scrollable, per-user most-recently-used card rows (**Workouts & Circuits**, **Video Workouts (SmartTube)**, **Rowing Games**, **Streaming Apps (+ Ghost HUD)**, and **Rower & Settings**), plus optional per-user **Pull-to-Start**.
- **Static Scenic Water Photographs:** 5 bundled 1080p water photographs (*Alpine Lake Sunrise*, *Turquoise Lagoon*, *Golden Hour River*, *Ocean Sunset Horizon*, *Misty Forest Lake*) plus custom photo import from device storage, saved per profile.
- **3D Rocket Fighter Chase, Vertical Rocket & Scenic Water Views:** 3D sky-island starship chase with wattage-reactive plasma exhaust, pursuing interceptor squadron, and power-up pickups, alongside Vertical Ghost Rocket and Scenic Water pace modes—plus mid-row award banners and post-row Mission Complete medal summaries.
- **Bluetooth LE Heart Rate Monitor (`0x180D`) & Apple Watch Support:** Tap **`Heart Rate (BLE)`** to scan and pair any standard BLE heart rate monitor—including **Apple Watch** (via free BLE bridge apps like **HeartCast** or **Echo**), chest straps (Polar, Wahoo, Coospo), armbands, and Garmin Broadcast. Shows live BPM + color-coded HR zones (`Z1`–`Z5`) on both the main dashboard and the floating Ghost HUD, remembers your device for auto-reconnect, and logs Avg/Max HR to workout summaries and history.
- **Full-Screen Streaming + Translucent Ghost HUD Overlay:** Launch Netflix, Prime Video, Disney+, Paramount+, Brave, Plex, or SmartTube full-screen (displaying each installed app's real launcher icon at runtime via Android `PackageManager`) with a floating smoked-glass Ghost Rocket HUD, opacity cycler, live HR + interval readout, and a one-tap **`✕ CLOSE & HOME`** button.
- **Family Profiles & Opt-In Family Board:** Instant profile switching with per-person ghosts, streaks, PRs, Trophy Shelf, and an opt-in 7-day Family Board.
- **Home Launcher, Wireless ADB & 2-Stage Screensaver:** Registered as `CATEGORY_HOME` (`singleTask`) with sticky immersive fullscreen (auto-hiding nav bar) and a built-in **📡 Wireless ADB** toggle (`port 5555`, persistent across reboots). After 10 minutes idle, dims into a drifting ambient clock over your water photo; after 5 more minutes (15 min total), powers off the display (`KEYCODE_SLEEP`) and wakes straight into the **Who's Rowing?** profile picker.

## Verified Serial Protocol (`/dev/ttyS1`)

- **Port:** `/dev/ttyS1` (symlinked at `/dev/ttyMT1`)
- **Settings:** `921600` baud, `8N1`, raw mode, `<LF><CR>` (`\n\r`) terminated ASCII
- **Rower → Tablet (RX):**
  - `di2 <deltaMeters> <handleForce> <driveWatts> <handlePosM> <sampleIdx>` (~120 Hz live telemetry)
  - `ds2 <catchPosM> <finishPosM> <strokeDistM> <strokeAvgWatts> <startIdx> <endIdx> <strokeCount>` (per-stroke summary)
  - `dd <dragFactor> <val2> <val3>` (measured flywheel deceleration drag on coast-down)
  - `rl <drag>` (confirmation echo after `Cl <drag>`)
- **Tablet → Rower (TX, credit `RubikCubbed` on `r/Hackrow`):**
  - `Cl <drag>\n\r` → `rl <drag>` (set electromagnetic drag, e.g. `Cl 104` for standard water feel)
  - `Cv\n\r` → firmware/hardware version
  - `Ch\n\r` → board health / temperatures / bus voltage
  - `Cs\n\r` / `Cm 0\n\r` → start / stop continuous telemetry

## Build & Out-of-the-Box Install (Freshly Rooted Rower)

RowDeck automatically initializes `/dev/ttyS1` (`chmod 666`, `921600 8N1 raw`) and starts telemetry (`Cs`) via Magisk `su` on launch, so it works out of the box with no third-party companion apps required.

1. Build the debug APK (`./gradlew assembleDebug` or in Android Studio).
2. Run the included one-command setup script over ADB to install RowDeck, grant Ghost HUD overlay & BLE Heart Rate permissions, enable Bluetooth, set RowDeck as the default Home launcher, configure 5-minute idle sleep, and install a standalone `/data/adb/service.d/99-rowdeck-serial.sh` boot script:
   ```bash
   ./extras/setup-fresh-rower.sh
   ```
   *(Pass an ADB serial as the first argument if multiple devices are connected, e.g. `./extras/setup-fresh-rower.sh <SERIAL>`.)*
3. *(Optional)* Generate the custom 1920×1080 **RowDeck** Android boot animation on macOS using `extras/bootanimation/build_rowdeck_bootanim.swift` and install it systemlessly via a Magisk module at `/data/adb/modules/rowdeck-bootanim/system/media/bootanimation.zip`.

## Notes

- Requires a rooted Android 10 console with Magisk (`su`) for serial writes (if SELinux blocks direct app writes to `/dev/ttyS1`) and force-stopping streaming apps on return.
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
