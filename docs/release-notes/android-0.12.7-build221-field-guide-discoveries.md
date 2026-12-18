# HikeJournal v0.12.7 Android build 221 · Field Guide discoveries

**Release scope** Android only.

## Android

- Restore the “New to your Field Guide” celebration when accepting an iNaturalist identification update for a species that is new to the guide.
- Check the guide before saving the update. Queue celebrations for batch approvals and avoid repeating them for species already in the guide or accepted in the same session.
- Refresh species and badge data after accepting an update.
- `versionName` remains `0.12.7`; `versionCode` increases from `220` to `221`.

## iOS

- No functional changes. No iOS build or archive.

## Web

- No functional changes. No web artifact.

## API and shared service

- No functional changes. Canonical `VERSION` remains `0.12.7`. No migration or deployment is required.

## Validation and log triage

- `./build_android.command personal` passed, including release lint, APK
  verification and strict AAB signature verification. The APK verifier reported
  no findings and the expected permanent signer
  `93b98887e3749cdb22d63ded7b4081706dd4b38a5a0e22aa86ab84f024355ea1`.
- On a disposable Android 15 emulator, build 220 installed and accepted build
  221 with `adb install -r`. The app launched with version code 221. Startup
  logs showed no app crash or ANR.
- Live iNaturalist approval was not exercised on the emulator. No automated
  test suite was run.

| Signed artifact | Size | SHA-256 |
| --- | ---: | --- |
| `HikeJournal-v0.12.7.apk` | 64,671,134 bytes | `8bd5b0ebe0bc4bba179d5ab856934bb6f2cfa8199a719c02b434b33496f91e21` |
| `HikeJournal-v0.12.7.aab` | 32,390,793 bytes | `ff17064e0ba1d4ee8746dfe004b70f4c0acb2ba841bc861e75ff382e25dfeaa4` |
