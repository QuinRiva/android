# This fork is Carl's house build of the Home Assistant app

`QuinRiva/android` builds **HA Earbuds**: the makers' stable release `2026.12.3` plus a fix that
makes a voice session started from Bluetooth earbuds listen and answer through them
(upstream issue home-assistant/android#6433). It is installed beside the Play Store app on
Carl's phone. The plan behind it is `plans/headset-voice-feedback/plan-app.mdx` in
QuinRiva/home-assistant.

## Never touch the makers' repository

- **No agent opens, comments on, or pushes anything to `home-assistant/android`**, and nothing
  goes to the reference fix's author (`Nosion/android`). The makers do not accept work from
  autonomous agents. The upstream pull request, when there is one, is Carl's alone to open.
- Inside a fork, `gh` aims at the parent repository by default. This clone has run
  `gh repo set-default QuinRiva/android`, and every `gh` call here names `-R QuinRiva/android`
  anyway. A pull request's base must be `QuinRiva/android:main`; check before creating one.
- The local `upstream` remote is fetch-only (its push URL is deliberately invalid).
- Never press "Sync fork" on GitHub.

## How the line works

- `main` is the tag `2026.12.3` plus our commits. It is **never synced** with the makers'
  `main`. Taking a newer stable release is a pull request that merges the makers' tag into `main`.
- Work lands by pull request into this fork's `main`, with the house `ship` skill
  (`~/house/skills/ship/ship`), merged by the agent once Carl says "ship it".
  `~/ha-android` is the main folder and refuses commits; work in a worktree.
- Commits that exist only for the house are titled `house: …` and are left out of any
  upstream pull request.
- Only two workflows are enabled: `house-build.yml` (ours) and the makers' `pr.yml` (format,
  lint, unit tests). Every other inherited workflow is disabled with `gh workflow disable`,
  leaving the files as they are so later merges from the makers do not conflict.

## The build

- `.github/workflows/house-build.yml` builds `:app:assembleMinimalRelease` on every push to a
  branch named `house/…` (and to `main`), signs it, and attaches the APK to a prerelease named
  for the run. The version code is the run number, so each build installs over the last.
- Application id `io.homeassistant.companion.android.minimal.earbuds`, launcher name
  "HA Earbuds". Flavour `minimal`: no Google libraries, so it cannot report location or take
  push notifications.
- **Signing certificate SHA-256 fingerprint:**
  `79:1C:49:76:8A:B9:4E:AD:C9:7B:B5:CB:F4:D5:6C:5E:0F:FC:E6:2D:D8:59:B7:76:ED:99:C7:8E:E5:5C:CA:37`
  (CN=HA Earbuds (house build), O=QuinRiva). A build signed by anything else is not ours.
- The keystore is `~/.config/house/ha-android-signing.p12` on sloth, its passwords and alias in
  `~/.config/house/ha-android-signing.env` (both mode 600). The build reads copies from the
  Actions secrets `HOUSE_KEYSTORE_FILE` (base64), `HOUSE_KEYSTORE_PASSWORD`,
  `HOUSE_KEYSTORE_ALIAS` and `HOUSE_KEYSTORE_ALIAS_PASSWORD`. Never print them. Losing the
  key means uninstalling the app and signing in again.
