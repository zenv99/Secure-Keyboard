#!/usr/bin/env bash
# Two release-signed APKs above v1.0.6 (versionCode 4434), plus the published v1.0.6 APK.
# Same signing key is required so adb install -r is an update, not a new install.
set -euo pipefail
OUT=release-apks
mkdir -p "$OUT"
PW="$(printf '%s' "${SK_KEYSTORE_PASSWORD:-}" | tr -d '[:space:]')"
if [ -z "${SK_KEYSTORE_B64:-}" ] || ! printf '%s' "$SK_KEYSTORE_B64" | tr -d '[:space:]' | base64 -d > "$RUNNER_TEMP/sk.jks" 2>/dev/null; then
  echo "Release signing key is missing. Refusing to build an APK that cannot update v1.0.6." >&2
  exit 1
fi
export SK_KEYSTORE_FILE="$RUNNER_TEMP/sk.jks"
export SK_KEYSTORE_PASSWORD="$PW"
export SK_VERSION_NAME="1.0.6"
AAPT="${ANDROID_HOME}/build-tools/37.0.0/aapt"
APKSIGNER="${ANDROID_HOME}/build-tools/37.0.0/apksigner"
EXPECTED=33eacd63355ee1b19abca1f997ea25a7946960bbf934411691273dde053c78d4

build_one() {
  local code="$1"
  local dest="$2"
  local name="${3:-1.0.6}"
  rm -rf app/build/generated/source/buildConfig app/build/outputs/apk/release
  export SK_VERSION_CODE="$code"
  export SK_VERSION_NAME="$name"
  ./gradlew --no-daemon --no-configuration-cache :app:assembleRelease -PskStripeLink=
  local apk
  apk="$(echo app/build/outputs/apk/release/*.apk)"
  cp "$apk" "$dest"
  local got
  got="$("$AAPT" dump badging "$dest" | sed -n 's/.*versionCode='\''\([0-9]*\)'\''.*/\1/p')"
  test "$got" = "$code"
  echo "built $dest versionCode=$got"
}

build_one 4435 "$OUT/sk-4435.apk"
build_one 4436 "$OUT/sk-4436.apk"
# Higher than the published v1.0.7 (versionCode 4459), same signing key. Not a release.
build_one 4460 "$OUT/sk-4460.apk" "1.0.7"
# The published v1.0.6 and v1.0.7 APKs. Their GitHub releases were removed; the tags are still
# there. Download the release when it exists, otherwise build the tagged source with the same
# key, version code and name. The certificate check below applies to both.
published_apk() {
  local tag="$1" code="$2" name="$3"
  local dest="$OUT/SecureKeyboard-${tag}.apk"
  if gh release download "$tag" --repo zenv99/Secure-Keyboard --pattern "SecureKeyboard-${tag}.apk" --dir "$OUT" --clobber 2>/dev/null; then
    echo "downloaded published $tag"
    return
  fi
  echo "release $tag is gone; building tag $tag as versionCode $code"
  git fetch --no-tags --depth=1 origin "refs/tags/${tag}:refs/tags/${tag}"
  local wt="$RUNNER_TEMP/src-${tag}"
  rm -rf "$wt"
  git worktree add --detach "$wt" "$tag"
  git -C "$wt" submodule update --init --recursive --depth=1
  # Same pinned voice model as this checkout (fetch_model.sh verified it).
  if [ -d app/src/main/assets/asr ]; then
    mkdir -p "$wt/app/src/main/assets"
    cp -r app/src/main/assets/asr "$wt/app/src/main/assets/"
  fi
  (
    cd "$wt"
    export SK_VERSION_CODE="$code" SK_VERSION_NAME="$name"
    unset SK_TEST_ABIS
    chmod +x ./gradlew
    ./gradlew --no-daemon --no-configuration-cache :app:assembleRelease -PskStripeLink=
  )
  cp "$(echo "$wt"/app/build/outputs/apk/release/*.apk)" "$dest"
  local got
  got="$("$AAPT" dump badging "$dest" | sed -n 's/.*versionCode='\''\([0-9]*\)'\''.*/\1/p')"
  test "$got" = "$code"
  echo "built $dest from tag $tag versionCode=$got"
  git worktree remove --force "$wt" || true
}
published_apk v1.0.6 4434 1.0.6
published_apk v1.0.7 4459 1.0.7

for apk in "$OUT/sk-4435.apk" "$OUT/sk-4436.apk" "$OUT/sk-4460.apk" "$OUT/SecureKeyboard-v1.0.6.apk" "$OUT/SecureKeyboard-v1.0.7.apk"; do
  digest="$("$APKSIGNER" verify --print-certs "$apk" | sed -n 's/.*SHA-256 digest: //p' | head -1)"
  echo "$apk cert $digest"
  test "$digest" = "$EXPECTED"
done
