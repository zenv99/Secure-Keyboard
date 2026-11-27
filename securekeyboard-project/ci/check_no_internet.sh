#!/usr/bin/env bash
set -euo pipefail
if [[ $# -lt 1 ]]; then echo "Usage: $0 <apk> [<apk> ...]" >&2; exit 2; fi
if ! command -v apkanalyzer >/dev/null 2>&1; then
  for d in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}"; do
    if [ -n "$d" ] && [ -x "$d/cmdline-tools/latest/bin/apkanalyzer" ]; then
      PATH="$d/cmdline-tools/latest/bin:$PATH"; break
    fi
  done
fi
command -v apkanalyzer >/dev/null 2>&1 || {
  echo "apkanalyzer is required to verify the merged APK manifest." >&2
  exit 2
}
for apk in "$@"; do
  [[ -f "$apk" ]] || { echo "APK not found: $apk" >&2; exit 2; }
  permissions="$(apkanalyzer manifest permissions "$apk")"
  manifest="$(apkanalyzer manifest print "$apk")"
  # Google Play build: the Play Billing library (one-time dictation unlock) merges in INTERNET,
  # ACCESS_NETWORK_STATE and com.android.vending.BILLING. Those three are allowed only when the
  # Billing library is really in the APK. The keyboard's own code still opens no connection
  # (check_privacy_sources.py scans the sources for network APIs).
  billing=0
  if grep -Fq 'com.google.android.play.billingclient.version' <<<"$manifest"; then billing=1; fi
  if grep -Fq "android.permission.INTERNET" <<<"$permissions" && [[ "$billing" != 1 ]]; then
    echo "FAIL: INTERNET permission found in $apk without the Play Billing library" >&2; exit 1
  fi
  if grep -Eq "android.permission.ACCESS_(COARSE|FINE|BACKGROUND)_LOCATION" <<<"$permissions"; then
    echo "FAIL: location permission found in $apk" >&2
    echo "$permissions" >&2
    exit 1
  fi
  # Only these permissions may ever ship. RECORD_AUDIO is hold-to-dictate, on device.
  # VIBRATE is optional keypress haptics and is off unless the user turns it on.
  allowed='^(android\.permission\.(VIBRATE|RECORD_AUDIO)|.*\.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION)$'
  if [[ "$billing" == 1 ]]; then
    allowed='^(android\.permission\.(VIBRATE|RECORD_AUDIO|INTERNET|ACCESS_NETWORK_STATE)|com\.android\.vending\.BILLING|.*\.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION)$'
  fi
  unexpected="$(grep -Ev "$allowed" <<<"$permissions" || true)"
  if [[ -n "$unexpected" ]]; then
    echo "FAIL: unexpected permissions in $apk:" >&2; echo "$unexpected" >&2; exit 1
  fi
  if ! grep -Fq 'android:allowBackup="false"' <<<"$manifest"; then
    echo "FAIL: allowBackup is not false in $apk" >&2; exit 1
  fi
  if ! grep -Eq 'android:dataExtractionRules="@' <<<"$manifest"; then
    echo "FAIL: data extraction rules are not declared in $apk" >&2; exit 1
  fi
  if ! grep -Eq 'android:fullBackupContent="@' <<<"$manifest"; then
    echo "FAIL: legacy full-backup rules are not declared in $apk" >&2; exit 1
  fi
  if [[ "$billing" == 1 ]]; then
    echo "PASS: only Play Billing network permissions (INTERNET, ACCESS_NETWORK_STATE, BILLING); backup and device-transfer controls declared in $apk"
  else
    echo "PASS: no INTERNET permission; backup and device-transfer controls declared in $apk"
  fi
done
