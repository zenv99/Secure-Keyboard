#!/usr/bin/env bash
# Builds the tiny host app the tap benchmark types into. It is not the keyboard.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/tapbench" && pwd)"
SDK="${ANDROID_HOME:-/home/ubuntu/android-sdk}"
BT="$SDK/build-tools/37.0.0"
JAR="$SDK/platforms/android-34/android.jar"
OUT="${1:-$ROOT/build}"
rm -rf "$OUT"
mkdir -p "$OUT/compiled" "$OUT/classes"
"$BT/aapt2" compile -o "$OUT/compiled" "$ROOT/AndroidManifest.xml" >/dev/null 2>&1 || true
# aapt2 link wants the manifest as a source, not a compiled xml.
"$BT/aapt2" link -o "$OUT/base.apk" --manifest "$ROOT/AndroidManifest.xml" -I "$JAR" --min-sdk-version 21 --target-sdk-version 34
javac --release 17 -classpath "$JAR" -d "$OUT/classes" "$ROOT/BenchActivity.java"
"$BT/d8" --min-api 21 --output "$OUT" "$OUT/classes/app/securekeyboard/tapbench/"*.class
cd "$OUT"
unzip -q base.apk -d apk
mkdir -p apk/classes
# d8 writes classes.dex
cp classes.dex apk/classes.dex 2>/dev/null || cp "$OUT/classes.dex" apk/classes.dex
cd apk
# resources.arsc must stay uncompressed and 4-byte aligned on Android 11+.
zip -q -r -n .arsc "$OUT/unaligned.apk" .
"$BT/zipalign" -f -p 4 "$OUT/unaligned.apk" "$OUT/tapbench.apk"
"$BT/apksigner" sign --ks "$OUT/debug.keystore" --ks-pass pass:android --key-pass pass:android \
  --ks-key-alias androiddebugkey "$OUT/tapbench.apk" 2>/dev/null || {
  keytool -genkeypair -keystore "$OUT/debug.keystore" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=TapBench,O=local" >/dev/null
  "$BT/apksigner" sign --ks "$OUT/debug.keystore" --ks-pass pass:android --key-pass pass:android \
    --ks-key-alias androiddebugkey "$OUT/tapbench.apk"
}
echo "$OUT/tapbench.apk"
