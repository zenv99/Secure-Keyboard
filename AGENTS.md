# Rules for every coding agent in this repo

These rules come from Zen, the owner. They override any earlier instruction in a chat or task.

## Releases

- Never push to `main` directly. Every change goes through a pull request that Zen merges.
- Never create a GitHub release or tag by hand (`gh release create`, `git tag`, the API or the web page). Releases come only from the `publish` job in `securekeyboard-quality.yml`, after a merge to `main`, once every gate has passed.
- Never edit a release gate, threshold or expected value to make a failing check pass. Never mark a failing check optional. If a check can't pass, stop and tell Zen which check failed and why.
- Don't edit `.github/workflows/` or `securekeyboard-project/ci/brand_lock.*` unless Zen asked for that change in that pull request.
- A bad release gets fixed by a higher version. Never tell a user to uninstall or downgrade, because uninstalling deletes the words the keyboard has learned.

## Scope

- One pull request per fix or feature. If a pull request grows past about 300 changed lines (not counting generated test data), split it.
- Only change what Zen asked for. No unrequested "polish".
- The logo, launcher icon, store art, app name and colors are locked. The `brand-lock` job fails if they differ from `brand_lock.sha256`. They change only on a pull request that Zen labels `approved-by-zen`.

## Compute

- Every push runs the fast checks (build, privacy, unit tests), which take about 20 minutes. Run them locally before you push, and push finished work, not one-line test-setup fixes.
- The emulator gates (gate2, emulator-smoke, upgrade-from-v109, dictate-x86-v109, autocorrect-signed) run on a pull request only after it has the label `ready-for-test`. Add that label when the pull request is finished, not before.
- `dictate-arm64` and the screenshot jobs run only when started by hand.

## Reporting to Zen

- Report only what you checked, and say where you checked it: emulator, CI or Zen's phone.
- Give an ETA only if it comes from measured CI times.
- Send one update per milestone, not running commentary.
- When Zen says "stop", stop only the thing he was talking about, then confirm in one line.
