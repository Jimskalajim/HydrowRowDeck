@echo off
REM RowDeck 1-Click Setup for Windows (Rooted Android 10 Serial Rowing Console)
REM Usage:
REM   setup-fresh-rower.bat                  (auto-downloads latest GitHub Release APK)
REM   setup-fresh-rower.bat path\to\app.apk  (installs a local APK file)
setlocal enabledelayedexpansion

set "PKG=com.jimyvon.rowdeck"
set "APK_PATH=%~1"
set "TMP_APK=%TEMP%\RowDeck-latest.apk"

where adb >nul 2>&1
if errorlevel 1 (
    echo ERROR: adb was not found in PATH.
    echo Install Android Platform-Tools and ensure adb.exe is on your PATH.
    pause
    exit /b 1
)

if "%APK_PATH%"=="" (
    echo ==^> Downloading latest RowDeck APK from GitHub Releases...
    powershell -NoProfile -Command "$rel = Invoke-RestMethod 'https://api.github.com/repos/Jimskalajim/RowDeck/releases/latest'; $apk = $rel.assets | Where-Object { $_.name -like '*.apk' } | Select-Object -First 1; if (-not $apk) { exit 1 }; Invoke-WebRequest -Uri $apk.browser_download_url -OutFile '%TMP_APK%'"
    if errorlevel 1 (
        echo ERROR: Failed to download latest APK from GitHub Releases.
        pause
        exit /b 1
    )
    set "APK_PATH=%TMP_APK%"
)

if not exist "%APK_PATH%" (
    echo ERROR: APK not found at %APK_PATH%
    pause
    exit /b 1
)

echo ==^> 1/5 Installing RowDeck (%APK_PATH%)...
adb install -r "%APK_PATH%"
if errorlevel 1 (
    echo ERROR: adb install failed. Make sure your console is connected via USB or Wireless ADB.
    pause
    exit /b 1
)

echo ==^> 2/5 Granting Ghost HUD overlay and BLE Heart Rate permissions...
adb shell appops set %PKG% SYSTEM_ALERT_WINDOW allow
adb shell pm grant %PKG% android.permission.ACCESS_FINE_LOCATION
adb shell svc bluetooth enable

echo ==^> 3/5 Configuring default Home launcher and idle sleep settings...
adb shell cmd package set-home-activity %PKG%/.MainActivity
adb shell settings put global stay_on_while_plugged_in 0
adb shell settings put system screen_off_timeout 300000

echo ==^> 4/5 Installing standalone Magisk boot script for /dev/ttyS1...
adb shell "su -c 'mkdir -p /data/adb/service.d && printf \"#!/system/bin/sh\nsleep 5\nchmod 666 /dev/ttyS1 2>/dev/null\nstty -F /dev/ttyS1 921600 cs8 -cstopb -parenb raw -echo -crtscts 2>/dev/null\n\" > /data/adb/service.d/99-rowdeck-serial.sh && chmod 755 /data/adb/service.d/99-rowdeck-serial.sh'"

echo ==^> 5/5 Launching RowDeck...
adb shell am start -S -n %PKG%/.MainActivity

if exist "%TMP_APK%" del /f /q "%TMP_APK%" >nul 2>&1

echo.
echo Done! RowDeck is installed and ready.
echo Tip: Open Rower ^& Settings -^> "Console Setup & Apps" on the console to install SmartTube or Aurora Store in 1 tap.
pause
