# HikeJournal 0.12.6 (Android build 217)

## Android

- Adding hike photos now starts an Android foreground transfer while the app is open. The app uploads staged photos even if you leave during the import; the existing durable queue retries offline or interrupted transfers. No changes to the original-photo picker, EXIF handling, or local upload IDs.
- The sync banner distinguishes photos saved on the phone and queued from a transfer actually in progress.
- The “Possible new species” celebration can show from the single ID result before you accept it. Batch results are saved when the batch finishes and can display on the next app open. Acknowledging a result prevents the same celebration from replaying.
- Android version name: `0.12.6`; version code: `217`.

## Other platforms

- iOS: No functional changes; no iOS build or archive.
- Web: No functional changes; no web artifact.
- API: No functional changes; canonical `VERSION` remains `0.12.6`.

## Validation

- Android debug build, 206 JVM tests, and three focused Android 15 emulator tests passed. The emulator uploaded 39 staged test photos after the activity moved into the background, and verified completed celebration replay/deduplication and dialog rendering.
- The original phone's logs were unavailable. The local diagnosis identified a deferrable WorkManager handoff and a banner based on queue rows rather than a live transfer. The emulator tests used synthetic photos and did not use the production iNaturalist service.
- The personal release build and release lint passed. The APK verifier found no issues. The APK and strict AAB signature checks matched the permanent signing certificate.
- The previous and new APKs matched signer identity for API 26–27 and API 28–36. Build 217 installed over the published build 216 on Android 15 without uninstalling it, and launched without an app crash in the filtered runtime log.
- Release compilation emitted the existing deprecated location API warning in `SpeciesScreens.kt`.

| Signed artifact | SHA-256 |
| --- | --- |
| `HikeJournal-v0.12.6.apk` | `088c7928be9b2eda52b1f69e0926351271a69b2b70227f47e7aa7dd2a82fdaf6` |
| `HikeJournal-v0.12.6.aab` | `04d792dffddf72b0091803799a9b1fa2ac01b3ddc51ba483b672cb7fdd93119f` |
