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
# Every permission is granted at the install: a permission window left on top of the app would take the second launch.
adb install -r -g "$WORK/smoke.apk"
adb shell input keyevent KEYCODE_WAKEUP
adb shell svc power stayon true

fail() {
  echo "::error::$1"
  adb logcat -d -s AndroidRuntime:* ActivityManager:* ActivityTaskManager:* DEBUG:* | tail -n 80
  exit 1
}

# The screen of the launcher icon. It is started by name: a launch that does nothing is then an error of its own and not a silent miss.
ACTIVITY="$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$PACKAGE" | tr -d '\r' | tail -n 1)"
case "$ACTIVITY" in "$PACKAGE/"*) ;; *) fail "the package has no launcher screen ($ACTIVITY)" ;; esac

for start in first second; do
  adb shell am force-stop "$PACKAGE"
  sleep 3
  adb shell am start -W --activity-clear-task -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$ACTIVITY"
  sleep 25
  adb logcat -d > "$WORK/logcat.txt"
  if grep -qE "Process: ${PACKAGE//./\\.}(:[A-Za-z0-9_.]+)?, PID" "$WORK/logcat.txt"; then fail "the app crashed ($start start)"; fi
  if grep -q "ANR in ${PACKAGE}" "$WORK/logcat.txt"; then fail "the app stopped answering ($start start)"; fi
  [ -n "$(adb shell pidof "$PACKAGE" | tr -d '\r')" ] || fail "the app is not running 25 seconds after the $start start"
  adb shell dumpsys activity activities > "$WORK/activities.txt"
  grep -q "$PACKAGE/" "$WORK/activities.txt" || fail "the app has no screen 25 seconds after the $start start"
  echo "PASS  $start start: the app is open and the log holds no crash of it"
done
