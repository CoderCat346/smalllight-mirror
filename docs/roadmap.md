# Roadmap

Each milestone ends with a build that installs, runs, and does not lie about
what it did.

## v0.1 — Shell *(done — commit 4883831)*

- Compose app, dark-first theme, app icon.
- Home: large CTA, mode switch, top bar with the three-dot menu.
- Advanced / How it works / About screens (content real, actions stubbed).
- Gradle wrapper, CI-ready build, ADRs 0001–0009.

## v0.2 — Scan and plan, read-only

- All-files permission flow with explainer.
- MediaStore scan, fingerprint cache, exclusions.
- Real "reclaimable" estimate and a per-file preview list.
- Dry run: nothing is written. This is the milestone where the numbers get
  honest.

## v0.3 — Images

- Image engine (space saver), verification, atomic replace, journal.
- Metadata preservation, MediaStore reconciliation.
- Progress notification, pause/cancel, crash resume.
- First end-to-end "freed X" result.

## v0.4 — Video

- Media3 engine, resolution/bitrate caps, audio copy, HEVC option.
- Thermal and battery guards.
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
