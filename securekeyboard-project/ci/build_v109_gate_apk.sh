#!/usr/bin/env bash
# Signed APK of commit a57dd827 plus the Gate 2 measurement hook only.
# Autocorrect behavior is that commit. The hook types the corpus when asked.
set -euo pipefail
ROOT="$(pwd)"
DEST="$ROOT/release-apks"
WT="${RUNNER_TEMP:-/tmp}/v109-gate-src"
rm -rf "$WT"
# Actions checks out a shallow branch, which does not contain this commit.
git fetch --depth=1 origin a57dd827
git worktree add --detach "$WT" a57dd827
if [ ! -f "$WT/third_party/whisper.cpp/CMakeLists.txt" ]; then
  rm -rf "$WT/third_party/whisper.cpp"
  ln -s "$ROOT/third_party/whisper.cpp" "$WT/third_party/whisper.cpp"
fi
mkdir -p "$WT/app/src/main/java/helium314/keyboard/latin/gate" "$WT/app/src/main/assets/gate2"
cp "$ROOT/app/src/main/java/helium314/keyboard/latin/gate/Gate2Session.kt" \
  "$WT/app/src/main/java/helium314/keyboard/latin/gate/Gate2Session.kt"
cp "$ROOT/app/src/main/assets/gate2/corpus.tsv" "$WT/app/src/main/assets/gate2/corpus.tsv"
python3 "$ROOT/securekeyboard-project/ci/patch_v109_gate.py" "$WT"
(
  cd "$WT"
  export SK_VERSION_CODE=4400
  export SK_VERSION_NAME=1.0.9
  chmod +x ./gradlew
  ./gradlew --no-daemon --no-configuration-cache :app:assembleRelease
  mkdir -p "$DEST"
  cp app/build/outputs/apk/release/*.apk "$DEST/v109-gate.apk"
)
git worktree remove --force "$WT"
echo "built $DEST/v109-gate.apk"
