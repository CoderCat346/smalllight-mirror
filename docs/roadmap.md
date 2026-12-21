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

## v0.4 — PDF *(built, awaiting device test — ADR 0012)*

- PDFBox-Android engine: page/form image XObjects recompressed to JPEG at the
  policy quality and long-side cap, full-document rewrite so old images drop.
- Skip rules: JPEG 2000, JBIG2/CCITT, CMYK/Separation, soft/stencil masks,
  inline images, tiny image streams.
- PdfRenderer verification (page count, sampled page renders, ≥10 % shrink),
  atomic same-path replace, journal, Files-collection reconciliation.
- PDFs run in the same pass as photos (images first), with the same guards and
  summary; the preview estimates a conservative 15 % / 30 % reduction.
- No new language: pure Kotlin + Apache-2.0 PDFBox-Android.

## v0.5 — Big Light *(built, awaiting device test — ADR 0013, 0014)*

- Advanced → Big Light: user picks degraded photos via the system picker; only
  those files are processed.
- On-device FEQE enhancement through LiteRT, tiled 512 px with 32 px context,
  input capped at 4096 px long side, four CPU threads.
- Output is a new JPEG at quality 95 in `Pictures/Small Light/`; the original
  is never modified. EXIF copied, orientation baked in.
- Own `dataSync` service with progress notification, Cancel, thermal/battery
  pauses, result list with source → copy sizes.
- 196 KiB MIT model bundled in assets. No INTERNET permission; runtime code
  downloads rejected; larger models would use the ADR 0014 pinned-download
  path.

## v0.5.1 — Duplicate cleanup and diagnostics *(built, awaiting device test — ADR 0015, 0016)*

- Opt-in **Remove exact duplicate copies** in the plan dialog, off on every
  opening. Full-content SHA-256 only, deterministic keeper (oldest mtime, then
  shortest path), lazy scan with progress and cancel.
- Duplicate pass runs before compression; removed paths are excluded from
  compression work, journal rows are cleaned up, MediaStore rows are deleted
  with warnings instead of aborting the run.
- Optional map at `Documents/Small Light/duplicate-map-*.txt` listing kept and
  removed absolute paths; preflight write refuses deletion if it cannot be
  written, and updates per group.
- Developer mode in Advanced (off by default): local `.md` + `.json` reports
  under `Documents/Small Light/reports/`, optional auto-save after each run,
  and five self-checks. No telemetry, no new permission.
- Diagnostics schema 1 with JVM fixtures for plan replay and report totals.

## v0.6 — Video

- Media3 Transformer engine, resolution/bitrate caps, audio copy, HEVC option.
- Thermal and battery guards extended to long video work (guards already
  exist for the image/PDF run).
- Deep verification sample.

## v0.7 — Advanced rest of

- Exceptions (folders, files), "only these folders", single-file compression.
- Share-sheet intake (`ACTION_SEND`, `ACTION_SEND_MULTIPLE`).
- Per-type settings, codec choice, custom level, reset to defaults,
  export/import.
- History with per-file before/after and a run report.

## v0.8 — Background

- Scheduled runs (charging + idle), WorkManager.
- "Compress while charging overnight".
- Storage breakdown screen.

## v1.0 — Release

- F-Droid metadata, reproducible build, release signing.
- Localisation pass, accessibility pass.
- Store listing text, screenshots, privacy statement.
- Third-party licence screen generated from the dependency graph (must include
  PDFBox-Android, BouncyCastle, LiteRT and the Sensifai FEQE model notice).

## Backlog (not scheduled)

- Similar-photo review (perceptual hashes) as a separate opt-in screen; v0.5.1
  only removes byte-for-byte copies.
- Junk cleanup: empty folders, thumbnails, orphaned caches.
- AVIF encoding where hardware supports it.
- FFmpeg fallback for exotic containers (licence decision, ADR 0007).
- SAF-only mode for a Play-compatible variant.
- Shizuku support for users who dislike the All-files permission.
- Quick Settings tile / home-screen widget: "free space now".
- Restore-from-backup mode for users who opt into a temporary backup folder.
- Big Light 4× super-resolution mode for small images (400 KiB FEQE SR model
  or a larger downloadable model under ADR 0014), and Big Light for video/PDF.
- Big Light before/after comparison inside the app (currently the result list
  points at the saved copies).
- PDF structural clean-up (uncompressed content streams, duplicate resources)
  on top of image recompression.
