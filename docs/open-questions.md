# Open questions

Decisions we have not heard back on. Each has a **default already assumed in
the code**, so work is not blocked; change the default and the ADR that depends
on it when the answer arrives.

| # | Question | Default assumed | Affects |
| --- | --- | --- | --- |
| 1 | Package id `page.farba.smalllight`? | yes | ADR 0009 |
| 2 | Minimum Android version | API 26 (Android 8) | ADR 0009 |
| 3 | Branding: logo, accent colour, icon style | minimal warm-amber "small light" mark on near-black, generated adaptive icon | UI, store listing |
| 4 | Languages | English only for v1, strings extracted for translation | UI |
| 5 | Audio files: compress or leave alone? | leave alone; listed as "not compressed" | engine scope |
| 6 | Advanced features in v1 vs v1.1 | exceptions, folder-only, single file, share intake in v1; scheduling and history in v1.1 | roadmap |
| 7 | Scheduled runs | off by default, opt-in "while charging" | service |
| 8 | Temporary backup window | off; undo is a report, not a restore | ADR 0005 |
| 9 | Git remote | local repo; owner pushes to Codeberg | workflow |
| 10 | Release signing | debug key during development; release keystore generated on request, never committed | release |
| 11 | `how it works` copy | three plain-language steps, no codec names | UI |
| 12 | Super-mode confirmation | explicit checkbox + red button, once per run | UI |
| 13 | Big Light: replace the degraded file or keep it? | keep the original untouched; save an enhanced copy as `Pictures/Small Light/<name>-big-light.jpg` | ADR 0013 |
| 14 | Big Light scope | photos only in v0.5; video/PDF enhancement not offered | ADR 0013 |
| 15 | Downloading models/libraries at app start | no runtime code downloads; models under ~5 MB bundled; larger models need the ADR 0014 download path and INTERNET permission | ADR 0014 |
| 16 | PDF compression: what kinds are handled | raster JPEG/Flate images in page/form resources; inline images, JPEG 2000 and alpha/CMYK images skipped | ADR 0012 |
| 17 | Duplicate removal: on by default? | no; checkbox starts unchecked every run, and the map option starts unchecked | ADR 0015 |
| 18 | Duplicate identity and keeper | exact bytes only (full SHA-256); keep oldest modified, then shortest path, then lexical path | ADR 0015 |
| 19 | Duplicate map location | `Documents/Small Light/duplicate-map-YYYYMMDD-HHMMSS.txt`, optional, local only | ADR 0015 |
| 20 | Diagnostics output and privacy | developer mode off by default; reports under `Documents/Small Light/reports/`; no upload, no INTERNET | ADR 0016 |
| 21 | Video output container and codec | always MP4; H.264 default, HEVC optional in Advanced; non-MP4 containers rename to `.mp4` with the new name disclosed before the run | ADR 0002, 0005, 0017 |
| 22 | Video audio handling | copy when MP4 carries the source codec, otherwise transcode to AAC 128 kbps; silent stays silent; no AAC encoder skips the file | ADR 0002, 0017 |
| 23 | Video deep verification sample | every fifth video (ordinal 0, 5, 10, …) and every HEVC output decode five spread frames in addition to full scan and first/last frames | ADR 0005, 0017 |
| 24 | Exotic video formats | skip and report `unsupported_format` when the phone cannot decode/encode; no software or FFmpeg fallback in v0.6 | ADR 0002, 0007, 0017 |

## Answered

| Question | Answer | Recorded in |
| --- | --- | --- |
| What to compress in v1 | images, video, PDF | ADR 0002, 0006 |
| Engine | Media3/MediaCodec + platform image encoders + PDFBox | ADR 0002 |
| Distribution | Codeberg/F-Droid, All-files access | ADR 0004 |
| Safety model | verified in-place replace, no backup | ADR 0005 |
| Licence | MIT | ADR 0007 |
| Rust | not in v1 | ADR 0001 |
| Device testing | wireless adb to the owner's phone | docs/testing.md |
| PDF engine | PDFBox-Android 2.0.27.0, on-device, no new language | ADR 0012 |
| Big Light engine | LiteRT + bundled MIT FEQE model, tiled, on-device; original kept | ADR 0013 |
| Network / downloadable assets | Code never downloaded; tiny models bundled; large models only with pinned hash + user-visible download; no INTERNET permission yet | ADR 0014 |
| Duplicate cleanup | opt-in exact copies only, before compression, with an optional path map | ADR 0015 |
| Developer diagnostics | persisted switch, local `.md`/`.json`, optional auto-save, self-checks | ADR 0016 |
| Video pipeline | Media3 Transformer over hardware MediaCodec, MP4 output, end-to-end verification with deep sampling, in-flight pause watchdog | ADR 0002, 0005, 0017 |
