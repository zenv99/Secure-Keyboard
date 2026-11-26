#!/usr/bin/env bash
# Brand lock: the logo, launcher icon and store art may only change with Zen's OK.
#
# brand_lock.sha256 lists every approved brand file and its SHA-256 (taken from v1.0.9,
# the last logo Zen approved). This check fails when:
#   1. any listed file is missing or different,
#   2. a new launcher-icon or store-art file appears that is not listed, or
#   3. a pull request edits brand_lock.sha256 without the "approved-by-zen" label.
# To change the logo: Zen adds the label, and the PR updates the files and the list together.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
LIST=securekeyboard-project/ci/brand_lock.sha256
fail=0

if ! sha256sum --check --quiet "$LIST"; then
  echo "::error::Brand files differ from the approved set in $LIST."
  fail=1
fi

shopt -s nullglob
for f in app/src/main/res/mipmap-*/ic_launcher* app/src/main/res/drawable*/ic_launcher* \
         app/src/main/res/mipmap-anydpi-v26/* \
         fastlane/metadata/android/en-US/images/icon.png \
         fastlane/metadata/android/en-US/images/featureGraphic.png art/launcher_icon/*; do
  if ! awk '{print $2}' "$LIST" | grep -qxF "$f"; then
    echo "::error file=$f::New brand file that Zen has not approved."
    fail=1
  fi
done

if [ "${GITHUB_EVENT_NAME:-}" = "pull_request" ] && [ "${APPROVED:-false}" != "true" ]; then
  git fetch --quiet --depth=1 origin "${GITHUB_BASE_REF:-main}"
  if ! git diff --quiet FETCH_HEAD -- "$LIST"; then
    echo "::error file=$LIST::The approved brand list changed. Only Zen can approve that (label: approved-by-zen)."
    fail=1
  fi
fi

if [ "$fail" -ne 0 ]; then
  echo "Brand lock failed. Restore the approved files from v1.0.9, or ask Zen for the approved-by-zen label."
  exit 1
fi
echo "Brand lock OK: logo, icon and store art match the approved set."
