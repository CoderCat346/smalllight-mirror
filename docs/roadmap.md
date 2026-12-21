# Roadmap

Each milestone ends with a build that installs, runs, and does not lie about
what it did.

## v0.1 — Shell *(done — commit 4883831)*

- Compose app, dark-first theme, app icon.
- Home: large CTA, mode switch, top bar with the three-dot menu.
- Advanced / How it works / About screens (content real, actions stubbed).
- Gradle wrapper, CI-ready build, ADRs 0001–0009.

## v0.2 — Scan and plan, read-only *(built, awaiting device test)*

- All-files permission explainer and Settings hand-off, legacy runtime
  permissions on API 26–29.
- Multi-volume MediaStore scan (images, videos, PDFs), exclusions, snapshot
  index and debounced `ContentObserver` re-plan (ADR 0010).
- Real "reclaimable" estimate and per-file preview dialog; nothing written.
- Fingerprint cache moved to v0.3 with the journal — hashing only pays off
  against persistent identity (ADR 0003, 0010).

## v0.3 — Images *(built, awaiting device test)*

- WebP image engine for both modes, verification, atomic replace, Room
  journal with crash sweep (ADR 0011).
- Metadata preservation (EXIF/XMP, orientation baked in), MediaStore
  reconciliation including extension change to `.webp`.
- Foreground `dataSync` service with progress notification, pause/resume/
  cancel, thermal/battery pauses, run summary.
- Only photos run in this build; videos and PDFs remain estimated and the
  dialogs say so.

## v0.4 — Video

- Media3 engine, resolution/bitrate caps, audio copy, HEVC option.
- Thermal and battery guards extended to long video work (guards already
  exist for the image run).
- Deep verification sample.

## v0.5 — PDF

- PDFBox image recompression, skip rules, verification.
- Toggle in Advanced.

## v0.6 — Advanced

- Exceptions (folders, files), "only these folders", single-file compression.
- Share-sheet intake (`ACTION_SEND`, `ACTION_SEND_MULTIPLE`).
- Per-type settings, codec choice, custom level, reset to defaults,
  export/import.
- History with per-file before/after and a run report.

## v0.7 — Background

- Scheduled runs (charging + idle), WorkManager.
- "Compress while charging overnight".
- Storage breakdown screen.

## v1.0 — Release

- F-Droid metadata, reproducible build, release signing.
- Localisation pass, accessibility pass.
- Store listing text, screenshots, privacy statement.
- Third-party licence screen generated from the dependency graph.

## Backlog (not scheduled)

- Duplicate-file finder (hash-based) — often frees more than compression.
- Junk cleanup: empty folders, thumbnails, orphaned caches.
- AVIF encoding where hardware supports it.
- FFmpeg fallback for exotic containers (licence decision, ADR 0007).
- SAF-only mode for a Play-compatible variant.
- Shizuku support for users who dislike the All-files permission.
- Quick Settings tile / home-screen widget: "free space now".
- Restore-from-backup mode for users who opt into a temporary backup folder.
