# Testing

The app's failure mode is data loss, so tests are weighted towards *not
destroying things* rather than towards coverage percentages.

Current state: 115 JVM unit tests pass (`./gradlew :app:testDebugUnitTest`),
including duplicate finding/mapping, PDF estimation, Big Light tiling/naming
and diagnostics fixture/schema tests. `:app:assembleDebug` and
`:app:assembleDebugAndroidTest` succeed, and all ten instrumented test classes
for shipped features are written and compile. Instrumented tests have not run
yet because no device is connected (`./gradlew connectedDebugAndroidTest`).

## Layers

### 1. JVM unit tests — `tests/unit/`

Pure Kotlin, no device, fast enough to run on every save.

| Target | What must be proven |
| --- | --- |
| `SizeFormatTest` | Byte formatting stays human-readable across KB/MB/GB boundaries |
| `PolicyTest` | Mode presets produce the documented targets; capability flags follow the Android version; HEVC efficiency factor applies; `policyId` changes with every output-affecting knob |
| `SavingsEstimatorTest` | Estimates are monotonic in quality and pixels; super saver predicts smaller than space saver; skip rules (too small, already efficient, unsupported, unknown metadata) hold; video target sizes stay even and never upscale; PDF flat estimates are 15 % / 30 % and follow mode |
| `EnhanceSpecTest` | Big Light long-side cap and padding to multiples of 4; tile inner regions cover every pixel exactly once; input windows stay in bounds, are multiples of 4 and contain their inner region; context only on sides with neighbours; output names never collide or equal the source; unsafe picker names are sanitised |
| `PlannerTest` | Partitioning into eligible/pending/skipped, totals and savings, execution order (images → PDFs → videos, smallest first), top-savings preview, excluded prefixes, already-handled paths become skipped |
| `ImageTargetsTest` | Size caps and quality per mode, orientation preserved, no upscaling, PNG lossless only on API 30+, HEIC/AVIF capability flags, output names change to `.webp` |
| `PathPolicyTest` | `Android/data`, `Android/obb` and `.smalllight.tmp` excluded; temp path in the same directory; `.jpg`/`.png` → `.webp`, `-1`/`-2` collision suffixes, `.webp` source stays itself |
| `FileFingerprintTest` | Size + first/last MiB hash is stable, distinguishes content, handles small files |
| `DuplicateFinderTest` | Exact same-size copies grouped by full SHA-256; different middle bytes not grouped; keeper is oldest → shortest path → lexical; unknown mtime sorts last; missing/unreadable/zero-byte ignored; cancel stops before remaining hashes; progress over collisions; largest reclaim first |
| `DuplicateMapTest` | Timestamped file name; kept/removed block layout and totals; empty state; newlines neutralised |
| `DiagnosticsReportTest` | Plan fixture replays through `Planner` and matches expected totals/items; sample report fixture parses with coherent schema/totals/duplicate bytes; JSON encoder key set and parse-back; Markdown renders same facts; exception path sanitiser |
| `CompressionMarkerTest` | Encode/parse round-trip, tolerant of corrupt/foreign markers, policy match is exact, XMP packet extraction |
| `RunGuardsTest` | SEVERE pauses, resume only at LIGHT; low battery pauses only when not charging, threshold 15 %; thermal wins over user pause; unknown status never blocks |
| `LibrarySnapshotTest` | Sorting by (volume, id), O(n) diff for unchanged/changed/added/removed rows, same row id on two volumes stays distinct |
| `ArchitectureTest` | `core/` contains no `android.*` or `androidx.*` imports |
| `SettingsTest` *(v0.6)* | Defaults, reset, export/import round-trip, unknown keys tolerated |

Room journal persistence is not unit-tested on the JVM because Room needs an
Android SQLite provider; journal behaviour is covered by the instrumented
tests below (`JournalTest`, ADR 0011).

### 2. Instrumented tests — `tests/androidTest/`

Run on a device (or emulator) because codecs and MediaStore do not exist on the
JVM.

| Target | Status | What must be proven |
| --- | --- | --- |
| `ImageEngineTest` | written, compiles, **not run on device yet** | Portrait JPEG rotates by EXIF and is replaced by a smaller `.webp`; space saver keeps 2400 px, super saver caps at 1600 px; PNG becomes lossless WebP with identical sampled pixels; metadata (dates, make, GPS, marker) survives; re-running on a marked output is skipped as `already_compressed`; space saver and super saver wide-photo outputs meet their luma-PSNR floors |
| `ReplacePipelineTest` | written, compiles, **not run on device yet** | Failed verification leaves the original byte-identical with no target and no temp; undecodable input is rejected untouched; a stale temp from a crash is overwritten, not trusted; an occupied `.webp` target is left alone and `-1` is used |
| `JournalTest` | written, compiles, **not run on device yet** | Room rows: encoding → done/skipped/failed, key migration on extension change, `handledPaths` fast path, marker-confirmed done, `removePath` drops only the removed duplicate's row, `sweepInterrupted` for all three crash states |
| `MediaStoreTest` | written, compiles, **not run on device yet** | Row updated in place with `IS_PENDING` toggled; extension change inserts new row preserving `DATE_TAKEN`/`DATE_ADDED` and deletes the old one; missing row falls back to the scanner with a warning |
| `InterruptionTest` | written, compiles, **not run on device yet** | Simulated process kill mid-encode (journal row + written temp) is swept on the next start without touching the original, and a retry compresses it |
| `VideoEngineTest` *(v0.6)* | planned | MP4 fixture transcodes, container scans clean, duration preserved, audio survives |
| `PdfEngineTest` | written, compiles, **not run on device yet** | Scanned PDF shrinks, page count stays 2, text extracts, `PdfRenderer` opens the replaced file; encrypted and JPEG-2000-only PDFs are skipped untouched; garbage output and wrong page count fail `PdfVerifier`; corrupt input fails decode without touching the source. PDF inputs are generated in-test with PDFBox |
| `EnhanceEngineTest` | written, compiles, **not run on device yet** | A degraded JPEG is enhanced to the same dimensions, output is saved as a new file, the source stays byte-identical, a second run creates `-big-light-2.jpg`, and cancellation leaves no output |
| `DuplicateDeleteTest` | written, compiles, **not run on device yet** | Verified copy is removed through MediaStore then disk and its journal row disappears; stale size/mtime/hash skips deletion and keeps the row; provider refusal still unlinks the file and reports a warning; a changed kept copy aborts its group |
| `DuplicateMapWriteTest` | written, compiles, **not run on device yet** | Map preflight failure removes nothing; per-group plan is written before the first unlink; map update failure stops further groups' deletions; the written `duplicate-map-*.txt` lists every kept and removed path under the chosen Documents folder |
| `DiagnosticsReportAppTest` | written, compiles, **not run on device yet** | Generated report pair appears under `Documents/Small Light/reports/`, parses as schema 1, round-trips the report id and package, and replaces raw absolute paths in sanitised exceptions; self-checks all pass with storage access |

### 3. Manual — device matrix

At minimum: the owner's phone (the target device), one low-end/older Android
(API 26–28), and one with an SD card. Record results in
`docs/device-matrix.md` as devices are tested.

## Fixtures — `tests/fixtures/`

Committed binaries, small but real:

| File | Purpose |
| --- | --- |
| `photo-wide.jpg` | 2400×1800 JPEG, 479,431 B, with capture date and GPS EXIF |
| `photo-portrait.jpg` | Stored 1600×1200 with orientation 6 (displayed 1200×1600), 121,950 B, date and GPS |
| `screenshot.png` | 1080×2400 flat UI PNG, 17,534 B — the lossless WebP case |
| `notes.txt` | Non-media text, also used renamed as undecodable `.jpg` input |

Diagnostics fixtures (`tests/fixtures/diagnostics/`):

| File | Purpose |
| --- | --- |
| `plan-space-saver.json` | Planner inputs + expected totals/decisions; replayed by JVM tests |
| `sample-report.json` | Complete schema-1 diagnostics report; parsed and checked for coherent totals |

Planned for later milestones: `clip-3s.mp4`, `clip-rotated.mp4`,
`clip-truncated.mp4` (v0.6 video). `PdfEngineTest` builds its scanned,
encrypted and JPEG-2000 inputs in-test with PDFBox instead of committing
binary PDF fixtures.

Big Light model: `app/src/main/assets/models/Sensifai_Enhancement_TFLite.tflite`
(199,952 B) with its MIT `LICENSE.txt`; provenance is recorded in
`docs/references.md` and ADR 0013.

## Running

```sh
./gradlew :app:testDebugUnitTest      # JVM tests
./gradlew :app:assembleDebugAndroidTest  # compiles instrumented tests (no device needed)
./gradlew connectedDebugAndroidTest   # instrumented, needs a device
```

The gradle build and test suite take several minutes on a slow machine; do not
interrupt a first build after dependency changes.

## Quality floors

Compression is a quality trade, so the tests encode the trade:

| Mode | Image PSNR floor | Video VMAF (sampled) |
| --- | --- | --- |
| Space saver | 40 dB | ≥ 93 |
| Super space saver | 32 dB | ≥ 80 |

Image floor checks are implemented in `ImageEngineTest`: luma PSNR between
the source (scaled to the output size when the mode downscales) and the
compressed output is sampled every second pixel and must meet 40 dB (space
saver) and 32 dB (super saver). A preset change that drops below the floor
fails the build on a device. Video VMAF sampling is still planned for v0.6
and will only run on short clips because it is slow.

## What is deliberately not tested

- OEM codec quirks on every SoC — impossible; mitigated by runtime
  verification and the planned deep-verify sample (ADR 0005).
- MediaStore fallback `MediaScannerConnection` completing asynchronously
  within a fixed time — device-dependent; tests assert the warning path.
- UI pixel rendering — Compose previews and manual checks cover it; screenshot
  tests are not worth the maintenance for four screens.
