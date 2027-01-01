#!/usr/bin/env bash
# RowDeck 1-Click Out-of-the-Box Setup for a Rooted Android 10 Serial Rowing Console
#
# Usage:
#   ./extras/setup-fresh-rower.sh                     # Auto-downloads latest GitHub Release APK
#   ./extras/setup-fresh-rower.sh "" path/to/app.apk  # Installs a specific local APK
#   ./extras/setup-fresh-rower.sh 192.168.1.50:5555   # Targets a specific ADB serial / IP
set -euo pipefail

SERIAL_ARG=()
if [[ -n "${1:-}" ]]; then
  SERIAL_ARG=(-s "$1")
fi

APK_PATH="${2:-}"
PKG="com.jimyvon.rowdeck"
TMP_APK=""

cleanup() {
  if [[ -n "$TMP_APK" && -f "$TMP_APK" ]]; then
    rm -f "$TMP_APK"
  fi
}
trap cleanup EXIT

if [[ -z "$APK_PATH" ]]; then
  if [[ -f "app/build/outputs/apk/release/app-release.apk" ]]; then
    APK_PATH="app/build/outputs/apk/release/app-release.apk"
  elif [[ -f "app/build/outputs/apk/debug/app-debug.apk" ]]; then
    APK_PATH="app/build/outputs/apk/debug/app-debug.apk"
  else
    echo "==> Downloading latest RowDeck APK from GitHub Releases..."
    RELEASE_URL=$(curl -fsSL "https://api.github.com/repos/Jimskalajim/RowDeck/releases/latest" \
      | sed -n 's/.*"browser_download_url":[[:space:]]*"\([^"]*\.apk\)".*/\1/p' | head -n 1)
    if [[ -z "$RELEASE_URL" ]]; then
      echo "Could not find a published .apk on GitHub Releases."
      echo "Pass a local APK path or build one first with: ./gradlew assembleRelease"
      exit 1
    fi
    TMP_APK="$(mktemp /tmp/rowdeck-XXXXXX.apk)"
    curl -fSL "$RELEASE_URL" -o "$TMP_APK"
    APK_PATH="$TMP_APK"
  fi
fi

if [[ ! -f "$APK_PATH" ]]; then
  echo "APK not found at: $APK_PATH"
  exit 1
fi

echo "==> 1/5 Installing RowDeck ($APK_PATH)..."
adb "${SERIAL_ARG[@]}" install -r "$APK_PATH"

echo "==> 2/5 Granting Ghost HUD overlay & BLE Heart Rate permissions..."
adb "${SERIAL_ARG[@]}" shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow
adb "${SERIAL_ARG[@]}" shell pm grant "$PKG" android.permission.ACCESS_FINE_LOCATION || true
adb "${SERIAL_ARG[@]}" shell svc bluetooth enable || true

echo "==> 3/5 Configuring default Home launcher & idle screen settings..."
adb "${SERIAL_ARG[@]}" shell cmd package set-home-activity "$PKG/.MainActivity"
adb "${SERIAL_ARG[@]}" shell settings put global stay_on_while_plugged_in 0
adb "${SERIAL_ARG[@]}" shell settings put system screen_off_timeout 300000

echo "==> 4/5 Installing standalone Magisk boot script for /dev/ttyS1..."
adb "${SERIAL_ARG[@]}" shell su -c "mkdir -p /data/adb/service.d && cat <<'EOF' > /data/adb/service.d/99-rowdeck-serial.sh
#!/system/bin/sh
# Ensure /dev/ttyS1 is ready for RowDeck at 921600 8N1 raw on boot
sleep 5
chmod 666 /dev/ttyS1 2>/dev/null
stty -F /dev/ttyS1 921600 cs8 -cstopb -parenb raw -echo -crtscts 2>/dev/null
EOF
chmod 755 /data/adb/service.d/99-rowdeck-serial.sh"

echo "==> 5/5 Launching RowDeck..."
adb "${SERIAL_ARG[@]}" shell am start -S -n "$PKG/.MainActivity"

echo ""
echo "Done! RowDeck is installed and ready."
echo "Tip: Open Rower & Settings -> 'Console Setup & Apps' on the console to install SmartTube or Aurora Store in 1 tap."
