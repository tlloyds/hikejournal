# HikeJournal Android v0.12.5 build 216 release evidence

**Release scope:** Android only. Android `versionName` and canonical `VERSION`
remain `0.12.5`; Android `versionCode` increased from 215 to 216.

## Build and artifact verification

- `./build_android.command personal`: **passed**.
- Release Kotlin compilation and vital lint: **passed**.
- APK release verifier: **PASS, no findings**. Package
  `com.hikejournal.app`, version `0.12.5`, build `216`, target SDK `36`, and
  signer SHA-256 `93:B9:88:87:E3:74:9C:DB:22:D6:3D:ED:7B:40:81:70:6D:D4:B3:8A:5A:0E:22:AA:86:AB:84:F0:24:35:5E:A1`.
- Strict AAB JAR signature verification: **passed**.
- AAB and APK signer identities matched the configured permanent signer.
- Required native ABIs were present: `arm64-v8a`, `armeabi-v7a`, `x86`, and
  `x86_64`.

## Upgrade lineage

The previous GitHub release APK for build 215 has SHA-256
`3c771f2a41a6b21486b087cb18f3c9dfccba59b7640e73f8f0bb7d018ad4767e`.
`apksigner` verified the previous and new APKs against the configured lineage:

- API 26–27: APK Signature Scheme v2, previous certificate SHA-256
  `e5:be:9f:29:c9:22:01:c8:67:19:86:8d:e1:ab:34:04:ba:d2:70:87:6b:41:b2:b6:9c:11:0b:68:9c:73:ac:1c`.
- API 28–36: APK Signature Scheme v3, permanent certificate SHA-256
  `93:b9:88:87:e3:74:9c:db:22:d6:3d:ed:7b:40:81:70:6d:d4:b3:8a:5a:0e:22:aa:86:ab:84:f0:24:35:5e:a1`.
- On Android 15 `HikeJournalPixel`, build 215 installed successfully, build 216
  replaced it with `adb install -r`, and the updated app launched. The AVD was
  clean before the upgrade; this verifies signing/install compatibility but
  does not claim retention of pre-existing user data.

## Final artifact checksums

| Artifact | SHA-256 |
| --- | --- |
| `dist/HikeJournal-v0.12.5.apk` | `e8b8695815156781ed7320d763eedaecac813793a3fdf2347e7c3a846692f0ac` |
| `dist/HikeJournal-v0.12.5.aab` | `fcf2dfb56dc8763c514327c3e756be561c840e5377daf4921de315094384edd6` |

## Runtime log triage

The filtered `AndroidRuntime:E` log was empty after launch. The emulator host
reported a snapshot-version mismatch while booting; boot and install completed.
The release compile emitted the existing deprecation warning for
`LocationManager.requestSingleUpdate` in `SpeciesScreens.kt`.

Unit test suites were not run.
