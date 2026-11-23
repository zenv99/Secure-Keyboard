#!/usr/bin/env bash
# Signed-APK autocorrect gate. The APK is built by the workflow before the emulator boots.
set -euo pipefail
cd "$(dirname "$0")/../.."
python3 securekeyboard-project/ci/emulator_ready.py settle
APK=release-apks/sk-autocorrect.apk
test -f "$APK"
bash securekeyboard-project/ci/build_tapbench.sh
PYTHONPATH=securekeyboard-project/ci python3 securekeyboard-project/ci/autocorrect_gate.py "$APK" | tee autocorrect-gate.log
