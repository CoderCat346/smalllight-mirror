# Testing

The app's failure mode is data loss, so tests are weighted towards *not
destroying things* rather than towards coverage percentages.

Current state: 115 JVM unit tests pass (`./gradlew :app:testDebugUnitTest`),
including duplicate finding/mapping, PDF estimation, Big Light tiling/naming
and diagnostics fixture/schema tests. `:app:assembleDebug` and
`:app:assembleDebugAndroidTest` succeed. Instrumented tests have not run yet
because no device is connected (`./gradlew connectedDebugAndroidTest`).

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
tests below (planned `JournalTest`, ADR 0011).

### 2. Instrumented tests — `tests/androidTest/`

Run on a device (or emulator) because codecs and MediaStore do not exist on the
JVM.

| Target | Status | What must be proven |
| --- | --- | --- |
| `ImageEngineTest` | written, compiles, **not run on device yet** | Portrait JPEG rotates by EXIF and is replaced by a smaller `.webp`; space saver keeps 2400 px, super saver caps at 1600 px; PNG becomes lossless WebP with identical sampled pixels; metadata (dates, make, GPS, marker) survives; re-running on a marked output is skipped as `already_compressed` |
| `ReplacePipelineTest` | written, compiles, **not run on device yet** | Failed verification leaves the original byte-identical with no target and no temp; undecodable input is rejected untouched; a stale temp from a crash is overwritten, not trusted; an occupied `.webp` target is left alone and `-1` is used |
| `JournalTest` *(next)* | planned | Room rows: encoding → done/skipped/failed, key migration on extension change, `handledPaths` fast path, `sweepInterrupted` for all three crash states |
| `MediaStoreTest` *(next)* | planned | Row updated in place with `IS_PENDING` toggled; extension change inserts new row preserving `DATE_TAKEN`/`DATE_ADDED` and deletes the old one; fallback scanner path |
| `InterruptionTest` *(next)* | planned | Process kill mid-encode (debug hook) leaves no `.tmp` and no damage on next sweep |
| `VideoEngineTest` *(v0.4)* | planned | MP4 fixture transcodes, container scans clean, duration preserved, audio survives |
| `PdfEngineTest` *(v0.4)* | planned (needs a fixture PDF) | Scanned PDF shrinks, page count stable, text still extractable, encrypted/JPEG-2000 inputs skipped, bad output rejected by PdfRenderer |
| `EnhanceEngineTest` *(v0.5)* | planned | A degraded JPEG is enhanced to the same dimensions, output is saved as a new file, the source stays byte-identical, a second run creates `-big-light-2.jpg` |
| `DuplicateDeleteTest` *(v0.5.1)* | planned | Verified copy removed through MediaStore then disk; stale size/mtime/hash skips deletion; provider refusal still unlinks and reports a warning; kept copy re-check aborts its group; journal row for removed path is gone |
| `DuplicateMapWriteTest` *(v0.5.1)* | planned | Map preflight failure removes nothing; per-group plan is written before deletion; map update failure stops further deletions; parser finds every removed path in `Documents/Small Light/duplicate-map-*.txt` |
| `DiagnosticsReportAppTest` *(v0.5.1)* | planned | Generated report pair appears under `Documents/Small Light/reports/`, parses as schema 1, and contains no path in sanitised exceptions |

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
`clip-truncated.mp4`, `scan-2p.pdf`, `signed.pdf`.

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

These floor checks are not implemented yet: current instrumented image tests
assert full decode, dimensions, metadata, pixel equality for lossless PNG and
the ≥10 % size rule. A PSNR check on the JPEG fixtures is the next addition.
A preset change that drops below the floor must fail the build once added;
VMAF will be sampled on short clips only because it is slow.

## What is deliberately not tested

- OEM codec quirks on every SoC — impossible; mitigated by runtime
  verification and the planned deep-verify sample (ADR 0005).
- MediaStore fallback `MediaScannerConnection` completing asynchronously
  within a fixed time — device-dependent; tests assert the warning path.
- UI pixel rendering — Compose previews and manual checks cover it; screenshot
  tests are not worth the maintenance for four screens.
