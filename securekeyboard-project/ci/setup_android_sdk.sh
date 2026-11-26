#!/usr/bin/env bash
# The arm64 GitHub image does not ship an Android SDK. Install the command-line tools when needed.
set -euo pipefail
if [ -n "${ANDROID_HOME:-}" ] && [ -x "${ANDROID_HOME}/cmdline-tools/latest/bin/sdkmanager" ]; then
  echo "ANDROID_HOME=${ANDROID_HOME}" >> "${GITHUB_ENV:-/dev/null}"
  exit 0
fi
SDK="${HOME}/android-sdk"
mkdir -p "${SDK}/cmdline-tools"
tmp="$(mktemp)"
curl -fsSL -o "${tmp}" https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
rm -rf "${SDK}/cmdline-tools/latest"
unzip -q "${tmp}" -d "${SDK}/cmdline-tools"
rm -f "${tmp}"
if [ -d "${SDK}/cmdline-tools/cmdline-tools" ]; then
  mv "${SDK}/cmdline-tools/cmdline-tools" "${SDK}/cmdline-tools/latest"
fi
if [ ! -x "${SDK}/cmdline-tools/latest/bin/sdkmanager" ]; then
  echo "sdkmanager was not installed" >&2
  exit 1
fi
if [ -n "${GITHUB_ENV:-}" ]; then
  echo "ANDROID_HOME=${SDK}" >> "${GITHUB_ENV}"
  echo "${SDK}/cmdline-tools/latest/bin" >> "${GITHUB_PATH}"
  echo "${SDK}/platform-tools" >> "${GITHUB_PATH}"
  echo "${SDK}/emulator" >> "${GITHUB_PATH}"
fi
export ANDROID_HOME="${SDK}"
echo "ANDROID_HOME=${SDK}"
