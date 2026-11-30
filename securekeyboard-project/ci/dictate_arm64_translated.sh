#!/usr/bin/env bash
# Hold-to-dictate with the shipped arm64-only APK on the x86_64 Android 34 image, whose arm64
# translation runs the arm64 speech library. Hosted arm64 runners have no KVM and no Linux arm64
# emulator package, so a native arm64 image cannot boot there.
set -euo pipefail
APK="${1:-release-apks/sk-dictate.apk}"
AAPT="${ANDROID_HOME}/build-tools/37.0.0/aapt"
libs="$(unzip -l "$APK" | awk '/ lib\// {print $4}' | cut -d/ -f2 | sort -u | tr '\n' ' ')"
echo "APK native ABIs: $libs"
test "$libs" = "arm64-v8a " || { echo "DICTATE_FAIL the APK must carry arm64-v8a only, got: $libs"; exit 1; }
abis="$(adb shell getprop ro.product.cpu.abilist | tr -d '\r')"
echo "device abilist: $abis"
case ",$abis," in *,arm64-v8a,*) ;; *) echo "DICTATE_FAIL this image cannot run arm64 code"; exit 1;; esac
bash securekeyboard-project/ci/build_tapbench.sh
set +e
PYTHONPATH=securekeyboard-project/ci python3 securekeyboard-project/ci/dictate_check.py hold "$APK"
rc=$?
if [ "$rc" -ne 0 ]; then
  # Why the keyboard stopped: the crash buffer names the signal and the library.
  echo "CRASH_BUFFER"
  adb logcat -d -b crash | tail -n 120 || true
  adb logcat -d | grep -E "Fatal signal|SIGILL|AndroidRuntime|libndk_translation|DEBUG +:" | tail -n 60 || true
fi
set -e
pkg="$("$AAPT" dump badging "$APK" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")"
cpu="$(adb shell dumpsys package "$pkg" | tr -d '\r' | sed -n 's/.*primaryCpuAbi=\([^ ]*\).*/\1/p' | head -1)"
echo "installed $pkg primaryCpuAbi=$cpu"
test "$cpu" = "arm64-v8a" || { echo "DICTATE_FAIL the keyboard did not run as arm64 (primaryCpuAbi=$cpu)"; exit 1; }
exit "$rc"
