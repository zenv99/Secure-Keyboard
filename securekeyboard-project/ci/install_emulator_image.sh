#!/usr/bin/env bash
# Download the API 34 emulator and system image. A truncated zip is retried.
set -u
SDKMANAGER="${ANDROID_HOME}/cmdline-tools/latest/bin/sdkmanager"
if [ ! -x "${SDKMANAGER}" ]; then
  echo "sdkmanager not found at ${SDKMANAGER}" >&2
  exit 1
fi
yes | "${SDKMANAGER}" --licenses >/dev/null || true
attempt=1
while [ "${attempt}" -le 3 ]; do
  echo "emulator image install attempt ${attempt}"
  if "${SDKMANAGER}" --install 'emulator' 'system-images;android-34;google_apis;x86_64'; then
    exit 0
  fi
  echo "emulator image install failed attempt ${attempt}" >&2
  attempt=$((attempt + 1))
  sleep $((attempt * 5))
done
exit 1
