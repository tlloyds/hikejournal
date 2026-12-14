# HikeJournal v0.12.7 Android build 220 · Yearbook stories

**Release scope:** Android and iOS. The GitHub release attaches the verified
Android APK and AAB. iOS source is built locally; there is no App Store Connect
upload or iOS archive. Web and API have no functional changes.

## Android

- Reworked Yearbook into a short, swipeable story with a photo cover, trail
  stats, a most-visited place, a field-guide highlight, a seasonal rhythm chart
  for yearly editions, and a closing question or milestone.
- Moved the full outings, records, seasonal species, milestones, open questions,
  monthly summaries, photographs, and guidance into the Field log. Cover and
  note editing, photo hide/restore, summary sharing, and PDF export remain
  available.
- Android `versionName`: `0.12.7`; `versionCode`: `220` (previously `219`).
- No API change or database migration is required.

| Signed artifact | Size | SHA-256 |
| --- | ---: | --- |
| `HikeJournal-v0.12.7.apk` | 64,671,134 bytes | `f0ed4a342539cbd3da2a88fc1460679e6d5d53eefc41a25e90405a2630bb4974` |
| `HikeJournal-v0.12.7.aab` | 32,385,601 bytes | `64e735f2a5fbb13f64a6a627ecc69dffac5d1c447a488e37c8f1de48af094820` |

## iOS

- Reworked Yearbook into the same swipeable recap and kept the complete records
  and photo controls available in Field log.
- `MARKETING_VERSION` remains `0.12.7`; `CURRENT_PROJECT_VERSION` remains `21`
  because this release does not include an App Store Connect upload.
- The iOS Simulator build passed. No iOS archive or automated test suite was
  run for this release.

## Web

- No functional changes; no artifact.

## API and shared service

- No functional changes; canonical `VERSION` remains `0.12.7`.
- No migration or deployment is required.

## Validation and log triage

- `./build_android.command personal`: passed; release lint, APK/AAB packaging,
  strict AAB signature verification, and permanent signer identity checks
  passed.
- APK release verifier: **PASS / no findings**. The canonical APK reports
  `versionName=0.12.7`, `versionCode=220`, and signer SHA-256
  `93b98887e3749cdb22d63ded7b4081706dd4b38a5a0e22aa86ab84f024355ea1`.
- The configured APK signing lineage contains the legacy debug certificate and
  the permanent release certificate. The build 219 APK and build 220 APK both
  verify with APK Signature Scheme v3.
- Android 15 disposable-emulator update: build 219 installed, accepted build
  220 with `adb install -r`, and launched. No fatal exception or app ANR
  appeared in the captured startup log. The package reported
  `versionName=0.12.7`, `versionCode=220` after the update.
- iOS Simulator `xcodebuild` build: passed. Android `:app:compileDebugKotlin`:
  passed. No automated test suites were run.
- Existing warning triage: Android reports the unrelated deprecated
  `LocationManager.requestSingleUpdate` use in `SpeciesScreens.kt`. Xcode's
  App Intents metadata extraction is skipped because the targets do not link
  `AppIntents`; neither warning failed its build. No Yearbook-specific build
  warning was reported.
