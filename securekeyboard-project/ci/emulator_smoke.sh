#!/usr/bin/env bash
# Runs inside the emulator: installs the debug keyboard, makes it the active keyboard, runs the smoke tests.
set -euo pipefail
# Pixel 7 class. A 320-wide cached image makes every letter tap miss.
adb shell wm size 1080x2400
adb shell wm density 420
sleep 1
echo "DISPLAY $(adb shell wm size) $(adb shell wm density)"
PKG=app.securekeyboard.keyboard.debug
# A cached emulator image can still have the release package. Its provider
# authority clashes with the debug package, so the debug install is refused.
adb shell pm uninstall app.securekeyboard.keyboard >/dev/null 2>&1 || true
adb shell pm uninstall "$PKG" >/dev/null 2>&1 || true
./gradlew --no-daemon --no-configuration-cache :app:installDebugNoMinify
IME="$(adb shell ime list -a -s | tr -d '\r' | grep "$PKG" | head -1)"
echo "IME: $IME"
test -n "$IME"
adb shell ime enable "$IME"
adb shell ime set "$IME"
# Gboard stays bound on a slow boot, and showSoftInput is then ignored.
adb shell ime disable com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME || true
adb shell ime set "$IME"
adb shell settings put secure show_ime_with_hard_keyboard 1
adb shell settings put secure default_input_method "$IME"
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO || true
# Dictation hold, send, the trackpad, the plus menu, and the mic/Send face
# (Settings search and a field that never reports a selection) live in this package.
set +e
./gradlew --no-daemon --no-configuration-cache :app:connectedDebugNoMinifyAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.package=helium314.keyboard.smoke
instrumented=$?
python3 securekeyboard-project/ci/device_release_checks.py
device_checks=$?
# The release-signed build of this commit. Debug and release cannot be installed together.
python3 securekeyboard-project/ci/release_show_hide.py release-apks/sk-4460.apk
show_hide=$?
python3 securekeyboard-project/ci/release_v110_gates.py release-apks/sk-4460.apk
v110=$?
python3 securekeyboard-project/ci/release_dictation_timing.py
timing=$?
v110=$((v110 || timing))
# Stock HeliBoard on the same sentences. A miss here does not fail the keyboard gate.
PYTHONPATH=securekeyboard-project/ci python3 securekeyboard-project/ci/heli_compare.py || true
set -e
mkdir -p emulator-screenshots
adb shell ls -l /data/local/tmp/sk-*.png
adb shell 'ls /data/local/tmp/sk-*.png' | tr -d '\r' | while read -r remote; do
  adb pull "$remote" "emulator-screenshots/$(basename "$remote")"
done
for name in trackpad-left trackpad-right trackpad-up trackpad-down send-single settings-search-send settings-search-mic shopee-send shopee-mic unspecified-send unspecified-mic autocorrect-sentence \
  plus-legacy-before plus-legacy-after-4435 plus-legacy-after-4436 \
  plus-custom-before plus-custom-after-4435 plus-custom-after-4436 \
  webull-chrome-bar-key-1-w webull-chrome-bar-key-2-e webull-chrome-bar-key-3-b \
  webull-chrome-bar-key-4-u webull-chrome-bar-key-5-l webull-chrome-bar-key-6-l \
  webull-chrome-bar-space webull-chrome-bar-backspace webull-chrome-bar-space-again \
  webull-chrome-page-key-1-w webull-chrome-page-key-2-e webull-chrome-page-key-3-b \
  webull-chrome-page-key-4-u webull-chrome-page-key-5-l webull-chrome-page-key-6-l \
  webull-chrome-page-space webull-chrome-page-backspace webull-chrome-page-space-again \
  bottom-letters bottom-multiline bottom-web emoji-hug; do
  test -s "emulator-screenshots/sk-${name}.png"
done
find emulator-screenshots -type f -name '*.png' -print
exit "$(( instrumented || device_checks || show_hide || v110 ))"
