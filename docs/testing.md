# Testing

The app's failure mode is data loss, so tests are weighted towards *not
destroying things* rather than towards coverage percentages.

## Layers

### 1. JVM unit tests — `tests/unit/`

Pure Kotlin, no device, fast enough to run on every save.

| Target | What must be proven |
| --- | --- |
| `SizeFormatTest` | Byte formatting stays human-readable across KB/MB/GB boundaries |
| `PolicyTest` | Mode presets produce the documented targets; capability flags follow the Android version; HEVC efficiency factor applies |
| `SavingsEstimatorTest` | Estimates are monotonic in quality and pixels; super saver predicts smaller than space saver; skip rules (too small, already efficient, unsupported, unknown metadata) hold; video target sizes stay even and never upscale |
| `PlannerTest` | Partitioning into eligible/pending/skipped, totals and savings, execution order (images → PDFs → videos, smallest first), top-savings preview, excluded prefixes |
| `LibrarySnapshotTest` | Sorting by (volume, id), O(n) diff for unchanged/changed/added/removed rows, same row id on two volumes stays distinct |
| `ArchitectureTest` | `core/` contains no `android.*` or `androidx.*` imports |
| `JournalTest` *(v0.3)* | State machine transitions; resume after crash; no double-processing; failure codes |
| `MarkerTest` *(v0.3)* | Encode/parse round-trip for every marker format; unknown/corrupt markers are ignored, never trusted |
| `PathPolicyTest` *(v0.3)* | Never touch Android/data, obb, `.nomedia` trees, app-private dirs, the app's own files |
| `SettingsTest` *(v0.6)* | Defaults, reset, export/import round-trip, unknown keys tolerated |

### 2. Instrumented tests — `tests/androidTest/`

Run on a device (or emulator) because codecs and MediaStore do not exist on the
JVM.

| Target | What must be proven |
| --- | --- |
| `ImageEngineTest` | JPEG/PNG/WebP fixtures re-encode, decode, and stay above the PSNR floor |
| `VideoEngineTest` | MP4 fixture transcodes, container scans clean, duration preserved, audio survives |
| `PdfEngineTest` | Scanned PDF shrinks, page count stable, text still extractable |
| `ReplacePipelineTest` | Temp file is atomic; failure leaves the original byte-identical (compare hash); metadata preserved |
| `MediaStoreTest` | Row updated, not duplicated; `DATE_TAKEN` survives; thumbnail regenerates |
| `InterruptionTest` | Process kill mid-encode (debug hook) leaves no `.tmp` and no damage |

### 3. Manual — device matrix

At minimum: the owner's phone (the target device), one low-end/older Android
(API 26–28), and one with an SD card. Record results in
`docs/device-matrix.md` as devices are tested.

## Fixtures — `tests/fixtures/`

Committed binaries, small but real:

| File | Purpose |
| --- | --- |
| `photo-4k.jpg` | 12 MP photo with EXIF orientation and GPS |
| `screenshot.png` | Flat-colour UI screenshot, the lossless case |
| `clip-3s.mp4` | H.264 240p, 3 s, AAC audio |
| `clip-rotated.mp4` | Portrait video with rotation metadata |
| `clip-truncated.mp4` | Cut mid-moov: must fail verification, not crash |
| `scan-2p.pdf` | Two-page scanned document with 300 DPI images |
| `signed.pdf` | Signed PDF: must be skipped untouched |
| `notes.txt` | Non-media file: must never be considered |

## Running

```sh
./gradlew test                 # JVM tests
./gradlew connectedAndroidTest # instrumented, needs a device
```

## Quality floors

Compression is a quality trade, so the tests encode the trade:

| Mode | Image PSNR floor | Video VMAF (sampled) |
| --- | --- | --- |
| Space saver | 40 dB | ≥ 93 |
| Super space saver | 32 dB | ≥ 80 |

A preset change that drops below the floor fails the build. VMAF is sampled on
short clips only, because it is slow.

## What is deliberately not tested

- OEM codec quirks on every SoC — impossible; mitigated by verification at
  runtime and the deep-verify sample (ADR 0005).
- UI pixel rendering — Compose previews and manual checks cover it; screenshot
  tests are not worth the maintenance for four screens.
