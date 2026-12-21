#!/usr/bin/env bash
# Writes app/src/main/baselineProfiles/baseline-prof.txt on the phone (Android 13+, no root):
# the app's profile build (no R8) and :benchmark's BaselineProfile journey. Leaves the debug
# build installed and Roketnas on, as tools/uitest.py does. Phone unlocked, screen on.
#   tools/baseline-profile.sh [serial]
set -euo pipefail
cd "$(dirname "$0")/.."
[ -n "${1:-}" ] && export ANDROID_SERIAL="$1"
PKG=dev.roketnas
OUT=/sdcard/Android/media/$PKG.benchmark/additional_test_output
DEST=app/src/main/baselineProfiles/baseline-prof.txt

./gradlew -q :app:assembleProfile :benchmark:assembleProfile :app:assembleDebug

broadcast() { adb shell am broadcast --include-stopped-packages -n $PKG/.PolicyReceiver -a "$PKG.$1" >/dev/null; }
start() { sleep 3; adb shell appops set $PKG 10008 allow; broadcast START; }

# Off while the APK goes in (a notification updated during the swap crashes the app).
broadcast STOP; sleep 1
adb install -r -t app/build/outputs/apk/profile/app-profile.apk >/dev/null
adb install -r -t benchmark/build/outputs/apk/profile/benchmark-profile.apk >/dev/null
start
adb shell rm -rf $OUT
log=$(adb shell am instrument -w -r --no-isolated-storage -e additionalTestOutputDir $OUT \
    -e class $PKG.benchmark.BaselineProfile $PKG.benchmark/androidx.test.runner.AndroidJUnitRunner)
tmp=.temp/baseline-profile; rm -rf "$tmp"; mkdir -p "$tmp"
adb pull $OUT "$tmp" >/dev/null || true
# baseline-prof, or with includeInStartupProfile only startup-prof (the same rules); the copy
# without a timestamp.
prof=$(find "$tmp" -name '*-baseline-prof.txt' | head -1)
[ -z "$prof" ] && prof=$(find "$tmp" -name '*-startup-prof.txt' | head -1)

broadcast STOP; sleep 1
adb install -r app/build/outputs/apk/debug/app-debug.apk >/dev/null
adb uninstall $PKG.benchmark >/dev/null || true
start

if ! grep -q "OK (" <<<"$log" || [ -z "$prof" ]; then
    grep -E "stack=|Error|FAIL" <<<"$log" | head -20 || true
    find "$tmp" -type f; tail -5 <<<"$log"
    echo "profil TIDAK ditulis (keluaran di $tmp)"; exit 1
fi
mkdir -p "$(dirname $DEST)"
cp "$prof" "$DEST"
echo "$(wc -l < "$DEST") aturan → $DEST"
