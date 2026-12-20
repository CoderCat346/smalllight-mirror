# Device matrix

Every real device the app has run on, and what happened. A row is filled in
only after a human has run a real compression pass; emulator runs are listed
separately and never count as device coverage.

## Tested

| Device | SoC | Android | Mode / build | Result | Notes |
| --- | --- | --- | --- | --- | --- |
| _none yet_ | | | | | Waiting for first install via wireless adb |

## Known constraints

| Constraint | Effect |
| --- | --- |
| API 26–27 | HEIC cannot be decoded, lossless WebP is unavailable; those files are skipped and reported |
| Android 11+ | `Android/data` and `Android/obb` are unreachable even with All-files access; excluded from scan |
| Android 15+ | `dataSync` foreground service has a 6 h/24 h budget; long first runs should be split by the planner once we measure real throughput |
| OEM encoders | Some produce files that only decode on-device; deep verification samples guard against it (ADR 0005) |

## How to test a build

1. Build: `./gradlew :app:assembleDebug`
2. Install on the device (wireless adb or opening the APK from the file manager).
3. Run the instrumented tests if adb is connected:
   `./gradlew connectedDebugAndroidTest`
4. Record the row above, including the failure codes from the run report if
   anything was skipped.
