# 0009 — Package name and SDK baseline

Status: accepted (package name pending owner confirmation)
Date: 2026-12-20

## Decision

| Item | Value | Why |
| --- | --- | --- |
| applicationId | `page.farba.smalllight` | Reverse-DNS of `farba.codeberg.page`; unique, no trademark clash |
| App label | `Small Light` | Product name |
| minSdk | 26 (Android 8.0) | Adaptive icons, Media3 comfort zone, >98 % of devices in 2026; below this the codec behaviour gets unpredictable |
| compileSdk | 37.2 (major 37, `minorApiLevel = 2`) | Compose 1.13 / AndroidX require minor 37.1+; 37.2 is the installed platform and needs AGP 9.4+ (we use 9.5.3) |
| targetSdk | 37 | Keeps the app honest about current background/foreground rules; target is always a major level |
| versionName | `0.1.0` during development, `1.0.0` at first release | |
| versionCode | monotonic integer, incremented per published APK | |

## Consequences

- API 26–27 cannot decode HEIC and cannot encode lossless WebP; those files are
  skipped there and the UI says why.
- Target 37 means foreground-service type declarations and notification
  permission are mandatory, not optional polish (see `architecture.md`).
- compileSdk is set with the `compileSdk { version = release(37) { minorApiLevel = 2 } }`
  block; the older `compileSdk = 37` assignment only reaches 37.0 and fails
  AndroidX's minimum-compile-SDK metadata check.
- If the package name changes, it must change before the first public APK;
  after that, changing it creates a second app on users' phones.

## Alternatives considered

- `page.farba.small_light` — underscores are legal but ugly in URLs and crash
  reports.
- `io.codeberg.farba.smalllight` — Codeberg is a host, not the organisation;
  `farba.codeberg.page` is the actual domain.
