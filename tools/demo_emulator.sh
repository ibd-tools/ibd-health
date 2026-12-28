#!/usr/bin/env bash
# Installs the debug app on a running emulator and fills it with invented data (DemoData.kt) for screenshots.
# Only ever talks to an emulator, never to a connected phone. Everything the app holds there is replaced.
# Emulator, once: sdkmanager emulator "system-images;android-36;google_apis;x86_64"
#                 avdmanager create avd -n ibd-demo -k "system-images;android-36;google_apis;x86_64" -d pixel_7
# Start:          emulator -avd ibd-demo
# Build first:    gradle assembleDebug assembleDebugAndroidTest
# Usage:          tools/demo_emulator.sh [en|de]
set -euo pipefail
cd "$(dirname "$0")/.."
APP=io.github.ibd_tools.ibdhealth
LANG_TAG="${1:-en}"
ADB="${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb"
# With several emulators: DEMO_SERIAL=emulator-5560
SERIAL="$("$ADB" devices | awk -v want="${DEMO_SERIAL:-}" '$2 == "device" && $1 ~ /^emulator-/ && (want == "" || $1 == want) { print $1; exit }')"
[ -n "$SERIAL" ] || { echo "No running emulator found"; exit 1; }
a() { "$ADB" -s "$SERIAL" "$@"; }

# Without the imitated camera cutout the status bar is 63 px high, so that cutting off 66 px removes all of it
for o in $(a shell cmd overlay list | tr -d '\r' | awk '/^\[x\].*\.emulation\./ { print $2 }'); do a shell cmd overlay disable --user 0 "$o"; done

a uninstall "$APP" > /dev/null 2>&1 || true
a uninstall "$APP.test" > /dev/null 2>&1 || true   # may be signed with another debug key
a install -r app/build/outputs/apk/debug/app-debug.apk
a install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
a shell pm grant "$APP" android.permission.POST_NOTIFICATIONS
for p in WRITE_MEDICAL_DATA READ_MEDICAL_DATA_LABORATORY_RESULTS READ_MEDICAL_DATA_MEDICATIONS; do
  a shell pm grant "$APP" "android.permission.health.$p"
done
OUT="$(a shell am instrument -w -e demo true -e lang "$LANG_TAG" -e class "$APP.DemoData" "$APP.test/androidx.test.runner.AndroidJUnitRunner")"
echo "$OUT"
grep -q "OK (1 test)" <<<"$OUT" || exit 1

a shell cmd locale set-app-locales "$APP" --locales "$LANG_TAG"
# Warm Material You palette; the app takes its colours from the system. Before the status bar, which a new palette resets.
SEED="${DEMO_SEED:-B5651D}"
K=android.theme.customization
a shell "settings put secure theme_customization_overlay_packages '{\"$K.system_palette\":\"$SEED\",\"$K.accent_color\":\"$SEED\",\"$K.color_source\":\"preset\",\"$K.theme_style\":\"TONAL_SPOT\"}'"
a shell cmd uimode night "${DEMO_NIGHT:-yes}" > /dev/null   # DEMO_NIGHT=no for the light theme
sleep 5
# Neutral status bar: fixed time, full battery, no notifications
a shell settings put global sysui_demo_allowed 1
demo() { a shell am broadcast -a com.android.systemui.demo -e command "$@" > /dev/null; }
demo enter; demo clock -e hhmm 1000; demo battery -e level 100 -e plugged false; demo notifications -e visible false
demo network -e wifi show -e level 4 -e fully true
a shell am start -n "$APP/.MainActivity" > /dev/null
