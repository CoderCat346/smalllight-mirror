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
| API 26–27 | HEIC cannot be decoded; those files are skipped and reported |
| Android 10 and below (API 26–29) | Lossless PNG → WebP is unavailable; PNG screenshots are skipped as unsupported, JPEG/WebP still encode |
| Android 9 and below (API 26–28) | No thermal status API (`currentThermalStatus` is API 29+); the thermal pause guard is inert, battery guard still works |
| Android 11+ | `Android/data` and `Android/obb` are unreachable even with All-files access; excluded from scan |
| Android 15+ | `dataSync` foreground service has a 6 h/24 h budget; long first runs should be split by the planner once we measure real throughput |
| OEM encoders | Some produce files that only decode on-device; deep verification samples guard against it (ADR 0005, 0017) |
| Video codecs | Output is always MP4; H.264 is the default and HEVC is optional in Advanced. A phone without a decoder for the input codec or an encoder for the chosen output codec skips the video as `unsupported_format` (no software fallback) |
| Video audio | Audio is copied when MP4 can carry it; otherwise AAC at 128 kbps is required or the video is skipped. Silent videos stay silent |
| Video containers | `.mp4`/`.m4v` keep their path; other extensions rename to a collision-safe `.mp4` (shown in the preview). MediaStore row replacement needs confirmation on a real device |
| Video verification time | Every output is scanned end-to-end and sampled/HEVC outputs decode extra frames, so long clips add real time and battery cost |
| Video VMAF floor | Not automated yet; verification proves validity, metadata, dimensions, duration and shrink, not perceptual quality |
| No wake lock | A run continues in a foreground service but the CPU may sleep if the phone dozes; keep the screen/phone awake while testing |
| No adb device yet | Instrumented tests are compiled but not executed; no real compression pass has been recorded |

## How to test a build

1. Build: `./gradlew :app:assembleDebug`
2. Install on the device (wireless adb or opening the APK from the file manager).
3. Run the instrumented tests if adb is connected:
   `./gradlew connectedDebugAndroidTest`
4. Record the row above, including the failure codes from the run report if
   anything was skipped.
