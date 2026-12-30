#!/usr/bin/env bash
# RowDeck Out-of-the-Box Setup for a Freshly Rooted Android 10 Serial Rower
# Usage: ./extras/setup-fresh-rower.sh [ADB_SERIAL] [APK_PATH]
set -euo pipefail

SERIAL_ARG=()
if [[ -n "${1:-}" ]]; then
  SERIAL_ARG=(-s "$1")
fi

APK_PATH="${2:-app/build/outputs/apk/debug/app-debug.apk}"
PKG="com.jimyvon.rowdeck"

if [[ ! -f "$APK_PATH" ]]; then
  echo "APK not found at: $APK_PATH"
  echo "Build it first with: ./gradlew assembleDebug"
  exit 1
fi

echo "==> 1/5 Installing RowDeck ($APK_PATH)..."
adb "${SERIAL_ARG[@]}" install -r "$APK_PATH"

echo "==> 2/5 Granting Ghost HUD overlay & BLE Heart Rate permissions..."
adb "${SERIAL_ARG[@]}" shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow
adb "${SERIAL_ARG[@]}" shell pm grant "$PKG" android.permission.ACCESS_FINE_LOCATION || true
adb "${SERIAL_ARG[@]}" shell svc bluetooth enable || true

echo "==> 3/5 Configuring default Home launcher & 5-min idle screen sleep..."
adb "${SERIAL_ARG[@]}" shell cmd package set-home-activity "$PKG/.MainActivity"
adb "${SERIAL_ARG[@]}" shell settings put global stay_on_while_plugged_in 0
adb "${SERIAL_ARG[@]}" shell settings put system screen_off_timeout 300000

echo "==> 4/5 Installing standalone Magisk boot script for /dev/ttyS1 (independent of other apps)..."
adb "${SERIAL_ARG[@]}" shell su -c "mkdir -p /data/adb/service.d && cat <<'EOF' > /data/adb/service.d/99-rowdeck-serial.sh
#!/system/bin/sh
# Ensure /dev/ttyS1 is ready for RowDeck at 921600 8N1 raw on boot
sleep 5
chmod 666 /dev/ttyS1 2>/dev/null
stty -F /dev/ttyS1 921600 cs8 -cstopb -parenb raw -echo -crtscts 2>/dev/null
EOF
chmod 755 /data/adb/service.d/99-rowdeck-serial.sh"

echo "==> 5/5 Launching RowDeck..."
adb "${SERIAL_ARG[@]}" shell am force-stop "$PKG"
adb "${SERIAL_ARG[@]}" shell am start -n "$PKG/.MainActivity"

echo "Done! RowDeck is installed and configured to run out of the box."
