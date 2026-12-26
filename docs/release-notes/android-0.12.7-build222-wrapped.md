# HikeJournal v0.12.7 Android build 222 · Wrapped

**Release scope** Android only.

## Android

- Open **Hikes → 2026 Wrapped** to play the year so far. Tap the date to pick a month, jump to last month, or revisit an earlier year.
- Tap or swipe through full-screen chapters, hold to pause, or use the playback controls. The closing recap waits for replay or sharing.
- See hike photos, mileage, recorded time, favorite places, field-guide discoveries and peak months when the journal supports them. GPS traces animate from saved tracks. A featured hike uses satellite imagery with a route drawing as a fallback.
- Hike photo totals use matching library entries. Otherwise the recap labels the count as field guide photos. Recorded time uses available durations, including cached route details. Missing durations are never estimated.
- The options menu keeps the field log, cover and note editor, photo visibility controls and PDF. Local edits survive refreshes. Hike covers outside the service’s observation gallery are device-local choices.
- Preview the share image with or without a cover. Both exports omit private notes, GPS coordinates, track geometry and place labels. The share image is rendered without source photo metadata.
- Android version code increases from 221 to 222. Version name remains 0.12.7.

## iOS

No functional changes. No build or archive.

## Web

No functional changes. No web artifact.

## API and shared service

No functional changes. Shared `VERSION` remains `0.12.7`. No deployment or migration.

## Validation and log triage

- Android 15 emulator regression suite passed 66 of 66 tests. After final photo visibility and export refinements, all four Wrapped instrumentation tests passed again. They exercised autoplay, pause, hold, tap, swipe, period selection, preview with and without the cover, and image and PDF access through FileProvider.
- Final unit suite passed 227 of 227 tests, including the regression for hiding one automatic cover and a 240-hike fixture. Debug lint reported zero errors, 99 warnings and 3 hints. No lint findings referenced Wrapped or Yearbook files.
- Reviewed the cover, GPS drawings, satellite view, monthly chart, final recap, and sharing preview with test data. No live account or production journal was used.
- `./build_android.command personal` passed release lint, the APK release verifier with no findings, strict AAB signature verification, and expected signer checks. The AAB archive integrity check passed.
- Builds 221 and 222 both verify with APK Signature Scheme v3 and the same signing lineage. The permanent signer SHA-256 is `93b98887e3749cdb22d63ded7b4081706dd4b38a5a0e22aa86ab84f024355ea1`.
- On an isolated Android 15 emulator, the signed APK installed over the legacy signing identity and separately over signed build 221 with `adb install -r`. The upgraded app launched as build 222. Startup logs showed no fatal exception or ANR. The non-debuggable release skipped debugger attachment and the emulator renderer retried with a fallback graphics configuration.

| Signed artifact | Bytes | SHA-256 |
| --- | ---: | --- |
| `HikeJournal-v0.12.7.apk` | 64,703,902 | `3573f4672b528a2e9acdff4d84969fbcca73f3ffa2f890a4f1ba5460d20371d0` |
| `HikeJournal-v0.12.7.aab` | 32,465,177 | `dae1e3889688744c10333a2e291effea9b0487a7ca55c49ea14d1cbc1277b659` |
