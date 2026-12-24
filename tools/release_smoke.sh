#!/usr/bin/env bash
# =============================================================================
# HYDRA-UMC-ANDROID-CONTROL - tools/release_smoke.sh
# Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
# GPL-3.0-or-later - see LICENSE
# =============================================================================
# Run by .github/workflows/release-smoke.yml with a booted emulator on adb. Signs the release APK with a key made here and thrown away (never the key of a release),
# installs it, starts the app twice and fails when the app closes, stops answering or writes a crash to the log. Usage: release_smoke.sh APK PACKAGE
set -euo pipefail
APK="${1:?apk}"
PACKAGE="${2:?package}"
WORK="$(mktemp -d)"
tools="$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -n 1)"

keytool -genkeypair -keystore "$WORK/smoke.jks" -storepass smoke-only -keypass smoke-only -alias smoke -keyalg RSA -keysize 2048 -validity 2 -dname "CN=throwaway smoke test" >/dev/null 2>&1
"${tools}zipalign" -f -p 4 "$APK" "$WORK/smoke.apk"
"${tools}apksigner" sign --ks "$WORK/smoke.jks" --ks-pass pass:smoke-only --key-pass pass:smoke-only "$WORK/smoke.apk"

adb logcat -c
adb install -r "$WORK/smoke.apk"
adb shell pm grant "$PACKAGE" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb shell input keyevent KEYCODE_WAKEUP
adb shell svc power stayon true

fail() {
  echo "::error::$1"
  adb logcat -d -s AndroidRuntime:* ActivityManager:* DEBUG:* | tail -n 80
  exit 1
}

for start in first second; do
  adb shell am force-stop "$PACKAGE"
  adb shell monkey -p "$PACKAGE" -c android.intent.category.LAUNCHER 1 >/dev/null
  sleep 25
  adb logcat -d > "$WORK/logcat.txt"
  if grep -qE "Process: ${PACKAGE//./\\.}(:[A-Za-z0-9_.]+)?, PID" "$WORK/logcat.txt"; then fail "the app crashed ($start start)"; fi
  if grep -q "ANR in ${PACKAGE}" "$WORK/logcat.txt"; then fail "the app stopped answering ($start start)"; fi
  [ -n "$(adb shell pidof "$PACKAGE" | tr -d '\r')" ] || fail "the app is not running 25 seconds after the $start start"
  adb shell dumpsys activity activities > "$WORK/activities.txt"
  grep -q "$PACKAGE/" "$WORK/activities.txt" || fail "the app has no screen 25 seconds after the $start start"
  echo "PASS  $start start: the app is open and the log holds no crash of it"
done
