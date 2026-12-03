#!/usr/bin/env bash
# Runs inside the emulator: the debug keyboard and SpaceDragTest only, then pulls the caret frame strips.
set -uo pipefail
python3 securekeyboard-project/ci/emulator_ready.py settle
PKG=app.securekeyboard.keyboard.debug
adb shell pm uninstall app.securekeyboard.keyboard >/dev/null 2>&1 || true
adb shell pm uninstall "$PKG" >/dev/null 2>&1 || true
./gradlew --no-daemon --no-configuration-cache :app:installDebugNoMinify -PskStripeLink= || exit 1
IME=""
for i in $(seq 1 30); do
  IME="$(adb shell ime list -a -s | tr -d '\r' | grep "$PKG" | head -1)"
  [ -n "$IME" ] && break
  sleep 2
done
echo "IME: $IME"
test -n "$IME" || exit 1
adb shell ime enable "$IME"
adb shell ime set "$IME"
adb shell ime disable com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME || true
adb shell ime set "$IME"
adb shell settings put secure show_ime_with_hard_keyboard 1
adb shell settings put secure default_input_method "$IME"
./gradlew --no-daemon --no-configuration-cache :app:connectedDebugNoMinifyAndroidTest -PskStripeLink= \
  -Pandroid.testInstrumentationRunnerArguments.class=helium314.keyboard.smoke.SpaceDragTest
tests=$?
mkdir -p caret-shots
for f in $(adb shell 'ls /data/local/tmp/sk-caret*.png' 2>/dev/null | tr -d '\r'); do adb pull "$f" caret-shots/; done
ls -l caret-shots
echo "TESTS_EXIT=$tests"
exit 0
