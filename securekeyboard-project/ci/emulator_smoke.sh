#!/usr/bin/env bash
# Runs inside the emulator. SHARD picks which part runs, so the parts run as parallel CI jobs:
#   instrumented   installs the debug keyboard and runs the instrumented smoke tests (helium314.keyboard.smoke)
#   device         device_release_checks.py: upgrade checks, learned data, the Chrome typing check
#   release-ui     release_show_hide.py, the dictation timing run, and the (non-gating) stock HeliBoard comparison
#   v110           release_v110_gates.py
#   all            everything in one emulator, in the old order (local use). The old behaviour kept:
#                  every part runs and the first failure code is reported at the end.
# In a shard the script stops on the first failing command (set -e) and the EXIT trap still dumps the
# logcat and pulls the screenshots, so a crash such as "keyboard window not found" ends the job in
# minutes instead of leaving the emulator running to the job timeout.
set -euo pipefail
SHARD="${SHARD:-all}"
PKG=app.securekeyboard.keyboard.debug

collect_evidence() {
  set +e
  echo "=== logcat: SecureKeyboard.Send / Dictation ==="
  # Only changes of the face, not every repeat of the same line.
  adb logcat -d -v time -s SecureKeyboard.Send:I SecureKeyboard.Dictate:I SecureKeyboard.Repeat:I TestRunner:I \
    | awk '{line=$0; sub(/^[^ ]+ [^ ]+ /, "", line); if (line != prev || $0 ~ /TestRunner/) print; prev=line}' | tail -n 400
  echo "=== end logcat ==="
  mkdir -p emulator-screenshots
  adb shell 'ls /data/local/tmp/sk-*.png' 2>/dev/null | tr -d '\r' | while read -r remote; do
    [ -n "$remote" ] && adb pull "$remote" "emulator-screenshots/$(basename "$remote")" >/dev/null 2>&1
  done
}
trap collect_evidence EXIT

python3 securekeyboard-project/ci/emulator_ready.py settle
# A cached emulator image can still have an installed keyboard. Its provider authority clashes with the
# debug package, and a newer installed versionCode makes the release-APK installs fail with
# INSTALL_FAILED_VERSION_DOWNGRADE. Every shard starts clean.
adb shell pm uninstall app.securekeyboard.keyboard >/dev/null 2>&1 || true
adb shell pm uninstall "$PKG" >/dev/null 2>&1 || true

install_debug_keyboard() {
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
}

run_instrumented() {
  install_debug_keyboard
  # Dictation hold, send, the trackpad, the plus menu, and the mic/Send face
  # (Settings search and a field that never reports a selection) live in this package.
  # A bigger log buffer, so the face and dictation lines of the early tests are still there at the end.
  adb logcat -G 16M >/dev/null 2>&1 || true
  adb logcat -c || true
  ./gradlew --no-daemon --no-configuration-cache :app:connectedDebugNoMinifyAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.package=helium314.keyboard.smoke
}
run_device() { python3 securekeyboard-project/ci/device_release_checks.py; }
run_show_hide() { python3 securekeyboard-project/ci/release_show_hide.py release-apks/sk-4460.apk; }
run_v110() { HOLD_CRASH_IS_EMULATOR=1 python3 securekeyboard-project/ci/release_v110_gates.py release-apks/sk-4460.apk; }
run_timing() { python3 securekeyboard-project/ci/release_dictation_timing.py; }
run_heli() {
  # Stock HeliBoard on the same sentences. A miss here never fails the keyboard gate.
  PYTHONPATH=securekeyboard-project/ci python3 securekeyboard-project/ci/heli_compare.py || true
}

case "$SHARD" in
  instrumented) run_instrumented ;;
  device)       run_device ;;
  release-ui)   run_show_hide; run_timing; run_heli ;;
  v110)         run_v110 ;;
  all)
    set +e
    run_instrumented; instrumented=$?
    run_device; device_checks=$?
    run_show_hide; show_hide=$?
    run_v110; v110=$?
    run_timing; timing=$?
    v110=$((v110 || timing))
    run_heli
    set -e
    collect_evidence
    exit "$(( instrumented || device_checks || show_hide || v110 ))"
    ;;
  *) echo "unknown SHARD '$SHARD'" >&2; exit 2 ;;
esac
