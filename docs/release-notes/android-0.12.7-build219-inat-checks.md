# HikeJournal Android v0.12.7 (build 219)

**Release scope:** Android release artifact. The same iNaturalist pagination fix is included in iOS source and was simulator-tested; this GitHub release contains no iOS archive or App Store Connect upload. Web and API have no functional changes.

## Android

- iNaturalist review now advances automatically through every successful 30-post page and reports progress until the check completes. A genuine iNaturalist pause or reconnect requirement remains resumable.
- The Field Guide no longer renders a null check date, and its iNaturalist and Blind spots actions stay readable on narrow screens.
- Android `versionName`: `0.12.7`; `versionCode`: `219` (previously 218).
- No API change or database migration is required.

| Signed artifact | Size | SHA-256 |
| --- | ---: | --- |
| `HikeJournal-v0.12.7.apk` | 64,671,134 bytes | `d1ab886d904735600d33c930b8281738e15a22db87312d2158fffd8f1a406f0d` |
| `HikeJournal-v0.12.7.aab` | 32,357,009 bytes | `ee9996f02d76a7e05746c2c983caf952152679daf2176dac26fa4da460bb1334` |

The APK passed the release verifier with no findings. Both artifacts matched the configured permanent signer, and strict AAB signature verification passed. The Android 15 disposable emulator installed build 218, then accepted build 219 as an in-place update; the installed package reported `versionCode=219`.

## iOS

- The client automatically advances through successful iNaturalist pages and displays “Checking…” while the job runs.
- iOS simulator build and tests passed: 89 passed, 0 failed. `MARKETING_VERSION` remains `0.12.7`; `CURRENT_PROJECT_VERSION` remains `21` because this release does not include an App Store Connect upload.
- No iOS archive is attached to this Android release.

## Web and API

- Web: No functional changes; no artifact.
- API/shared service: No functional changes; `VERSION` remains `0.12.7`; no migration or deployment is required.

## Validation and log triage

- Full Python suite: 670 passed, 1 skipped; one existing Starlette `BlockingPortal` deprecation warning.
- Android `:app:testDebugUnitTest`: passed. `./build_android.command personal`: passed, including release lint, signed APK/AAB packaging, strict AAB signature verification, expected permanent signer verification, and APK release verification with no findings.
- Android 15 build 218 → 219 in-place installation: passed on a disposable read-only emulator; no uninstall was used.
- iOS `./build_and_test.command`: 89 passed, 0 failed on iPhone 17 Pro Simulator.
- Focused iNaturalist API tests: 3 passed.
- The pre-existing Android `LocationManager.requestSingleUpdate` deprecation warning remains; no new build warnings were introduced by this fix.
