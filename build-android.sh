#!/bin/bash
# HYDRA_UMC_SCRIPT_STANDARD_HEADER_BEGIN
# *****************************************************************************
# Project   : HYDRA-UMC-ANDROID-CONTROL
# Script    : build-android.sh
# Purpose   : Incremental Android build and optional connected-device installation workflow.
# Author    : JuanenRac (Electro Hobby 3D)
# Email     : electrohobby3d@gmail.com
# Copyright : (C) 2026 JuanenRac
# License   : GPL-3.0-or-later - see LICENSE
# *****************************************************************************
# HYDRA_UMC_SCRIPT_STANDARD_HEADER_END
# HYDRA_UMC_SCRIPT_STANDARD_BANNER_BEGIN
printf '\n*******************************************************************************\n'
printf '%s\n' "* HYDRA-UMC-ANDROID-CONTROL - build-android.sh"
printf '%s\n' "* Mode      : INCREMENTAL BUILD"
printf '%s\n' "* Author    : JuanenRac (Electro Hobby 3D)"
printf '%s\n' "* Email     : electrohobby3d@gmail.com"
printf '%s\n' "* Copyright : (C) 2026 JuanenRac"
printf '%s\n' "* License   : GPL-3.0-or-later - see LICENSE"
printf '%s\n' "* ------------------------------------------------------------------------- *"
printf '%s\n' "* 1. Read the project version (building never changes it; use the explicit bump command)."
printf '%s\n' "* 2. Run this project's declared build, verification and packaging commands."
printf '%s\n' "* 3. Report the result and keep an interactive terminal open."
printf '%s\n' "*******************************************************************************"
printf '\n'
# HYDRA_UMC_SCRIPT_STANDARD_BANNER_END
# HYDRA_UMC_SCRIPT_STANDARD_VERSION_STEP
printf '%s\n' "Reading the project version (building never changes it)..."
HYDRA_UMC_VERSION_BUILT="$(python3 -c 'import json, pathlib, sys; print(json.loads(pathlib.Path(sys.argv[1]).read_text(encoding="utf-8"))["version"])' "$(dirname "$0")/hydra-umc.project.json")"
printf '%s\n' "      Building v${HYDRA_UMC_VERSION_BUILT:-unknown} (building never changes the version)"
echo

# Pauses for a keypress before the script's window closes - fires on every
# exit path (success or error) so a double-clicked terminal doesn't vanish
# before the result is readable.
pause_before_exit() {
    # Do not block CI, a pipe, or a launcher that has no interactive terminal.
    if [[ -t 0 && -t 1 ]]; then
        echo ""
        read -r -p "Press Enter to close this window..." _
    fi
}
cd "$(dirname "$0")" || { pause_before_exit; exit 1; }

# The Gradle project lives at the repo root
if [ ! -f "./gradlew" ]; then
    echo "Error: ./gradlew not found in $(pwd)."
    echo "Please ensure the Gradle wrapper files are present in the repository."
    pause_before_exit
    exit 1
fi

# Early Android SDK check
if [ ! -f "./local.properties" ] && [ -z "$ANDROID_HOME" ] && [ -z "$ANDROID_SDK_ROOT" ]; then
    echo "Attention: local.properties not found and environment variables not set."
    echo "   Gradle will likely fail as it won't know where the Android SDK is."
    echo "   Tip: Open this project once in Android Studio to generate local.properties."
    echo ""
fi

# AGP 9.3.1 needs JDK 21+
if java -version 2>&1 | grep -qE '1\.[5-8]\.| (1[0-9]|20)\.'; then
    echo "Attention: The active JDK appears to be older than JDK 21."
    echo "   AGP 9.3.1 requires JDK 21 or higher to run Gradle."
    echo "   Please install JDK 21+ or use the one bundled with Android Studio."
    echo ""
fi

echo "[1/3] Building application (APK Debug)..."
chmod +x gradlew
# -PhydraUmcReadOnly=true / HYDRA_UMC_CI=1: Gradle only reads
# version.properties and never writes it (the same flag build-test.sh uses
# for its compile-only, non-mutating CI check).
HYDRA_UMC_CI=1 ./gradlew assembleDebug -PhydraUmcReadOnly=true

if [ $? -ne 0 ]; then
    echo "Error: APK build failed. Please check the logs above."
    pause_before_exit
    exit 1
fi
echo "APK generated successfully."
echo ""

echo "[2/3] Searching for connected devices via USB/WiFi..."
if ! command -v adb &> /dev/null; then
    echo "Attention: 'adb' command not found."
    echo "The APK was generated at: app/build/outputs/apk/debug/app-debug.apk"
    echo "Install Android Platform Tools or transfer the APK manually."
    pause_before_exit
    exit 1
fi

adb devices
echo ""

echo "[3/3] Installing HYDRA-UMC on the device..."
adb install -r -d app/build/outputs/apk/debug/app-debug.apk

if [ $? -eq 0 ]; then
    echo ""
    echo "SUCCESS! The application was installed correctly on your device."
    echo "You can now open HYDRA-UMC Control on your phone."
else
    echo ""
    echo "Error during installation."
    echo "Make sure:"
    echo " 1. Your phone is connected via cable."
    echo " 2. Developer options are enabled."
    echo " 3. USB debugging is enabled and authorized."
    install_failed=1
fi

printf '%s\n' "Built v${HYDRA_UMC_VERSION_BUILT:-unknown}. Building never changes the version; to raise it run: python tools/hydra_project_tool.py bump"

pause_before_exit
if [ -n "${install_failed:-}" ]; then exit 1; fi
