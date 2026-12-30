# RowDeck — Native Android Rowing Performance Console

An ultra-lean, native Android (Kotlin Views) rowing dashboard and launcher built for rooted Android 10 serial-bus magnetic rowing consoles (`foenix_h`, Android 10 / 1.9 GB RAM). RowDeck talks directly to the electromagnetic brake controller over `/dev/ttyS1`—no Jetpack Compose overhead, no AccessibilityService scraping, and no virtual display lag.

## Features

- **Direct `/dev/ttyS1` Telemetry & Live Drag Control (`50–300`):** Reads real-time flywheel glide, handle force, drive watts, stroke cadence (`s/m`), and drag factor at ~120 Hz, and writes live electromagnetic drag changes (`Cl <drag>`) directly to the rower.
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
- **Projectivy-Style Personal Launcher & Wake-Up Profile Picker:** Wakes into a translucent dark-glass **Who's Rowing?** profile picker after configurable idle time (default 30 min) and opens each rower's personal start page with 5 horizontally scrollable, per-user most-recently-used card rows (**Workouts & Circuits**, **Video Workouts (SmartTube)**, **Rowing Games**, **Streaming Apps (+ Ghost HUD)**, and **Rower & Settings**), plus optional per-user **Pull-to-Start**.
- **Live-Animated Scenic Water Wallpapers:** 5 OpenGL ES 2.0 animated water backdrops (*Alpine Lake Sunrise*, *Turquoise Lagoon*, *Golden Hour River*, *Pacific Sunset Cove*, *Moonlit Midnight Bay*) plus custom photo import from device storage, saved per profile.
- **3D Rocket Fighter Chase, Vertical Rocket & Scenic Water Views:** 3D sky-island starship chase with wattage-reactive plasma exhaust, pursuing interceptor squadron, and Mario Kart–style item pickups, alongside Vertical Ghost Rocket and Scenic Water pace modes—plus mid-row award banners and post-row Mission Complete medal summaries.
- **Bluetooth LE Heart Rate Monitor (`0x180D`) & Apple Watch Support:** Tap **`Heart Rate (BLE)`** to scan and pair any standard BLE heart rate monitor—including **Apple Watch** (via free BLE bridge apps like **HeartCast** or **Echo**), chest straps (Polar, Wahoo, Coospo), armbands, and Garmin Broadcast. Shows live BPM + color-coded HR zones (`Z1`–`Z5`) on both the main dashboard and the floating Ghost HUD, remembers your device for auto-reconnect, and logs Avg/Max HR to workout summaries and history.
- **Full-Screen Streaming + Translucent Ghost HUD Overlay:** Launch Netflix, Prime Video, Disney+, Paramount+, Brave, or SmartTube full-screen with a floating smoked-glass Ghost Rocket HUD, opacity cycler, live HR + interval readout, and a one-tap **`✕ CLOSE & HOME`** button.
- **Family Profiles & Opt-In Family Board:** Instant profile switching with per-person ghosts, streaks, PRs, Trophy Shelf, and an opt-in 7-day Family Board.
- **Home Launcher & Smart Idle Sleep:** Registered as `CATEGORY_HOME` (`singleTask`) to boot straight into RowDeck, holding the screen awake only while actively rowing (+30s) so Android's idle sleep timeout turns the panel off cleanly.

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

## License

MIT — see [LICENSE](LICENSE).
