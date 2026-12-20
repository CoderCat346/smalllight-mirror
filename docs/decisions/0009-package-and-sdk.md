# 0009 — Package name and SDK baseline

Status: accepted (package name pending owner confirmation)
Date: 2026-12-20

## Decision

| Item | Value | Why |
| --- | --- | --- |
| applicationId | `page.farba.smalllight` | Reverse-DNS of `farba.codeberg.page`; unique, no trademark clash |
| App label | `Small Light` | Product name |
| minSdk | 26 (Android 8.0) | Adaptive icons, Media3 comfort zone, >98 % of devices in 2026; below this the codec behaviour gets unpredictable |
| compileSdk / targetSdk | 37 | Latest installed platform; targetSdk 37 keeps the app honest about current background/foreground rules |
| versionName | `0.1.0` during development, `1.0.0` at first release | |
| versionCode | monotonic integer, incremented per published APK | |

## Consequences

- API 26–27 cannot decode HEIC and cannot encode lossless WebP; those files are
  skipped there and the UI says why.
- Target 37 means foreground-service type declarations and notification
  permission are mandatory, not optional polish (see `architecture.md`).
- If the package name changes, it must change before the first public APK;
  after that, changing it creates a second app on users' phones.

## Alternatives considered

- `page.farba.small_light` — underscores are legal but ugly in URLs and crash
  reports.
- `io.codeberg.farba.smalllight` — Codeberg is a host, not the organisation;
  `farba.codeberg.page` is the actual domain.
