# Architecture

## Shape

```
┌──────────────────────────────────────────────────────────────┐
│ ui/            Compose screens, view models, navigation       │
├──────────────────────────────────────────────────────────────┤
│ service/       Foreground service, run manager, notifications │
├──────────────────────────────────────────────────────────────┤
│ core/          Policy · Planner · Savings estimator · RunGuards│
│                Markers · Paths · Run rules. Pure Kotlin.        │
├──────────────────────────────────────────────────────────────┤
│ engine/        ImageEngine · PdfEngine · EnhanceEngine         │
│                VideoEngine (Media3) · probes & verifiers       │
│                Each: encode → temp + verification              │
├──────────────────────────────────────────────────────────────┤
│ data/          MediaStore bridge · Room journal · DataStore   │
└──────────────────────────────────────────────────────────────┘
```

The dependency rule is one-way: `ui → service → core → engine/data`, and
`core` depends on nothing but the JDK. That is what makes the risky logic
(deciding what to touch, estimating savings, resuming a crashed run) testable
without a phone.

## The run

```
scan ──► plan ──► confirm ──► execute ──► verify ──► replace ──► report
  │        │                     │
  │        └─ dry-run numbers    └─ foreground service, one file at a time
  └─ MediaStore query per volume + in-memory snapshot diff (ADR 0010)
```

**Scan.** Query the typed `Images` and `Video` collections and `Files` for PDFs,
on every external volume. For each: size, mime, date, dimensions, duration
where cheap. Skip excluded paths (`Android/data`, `Android/obb`,
`*.smalllight.tmp`). Build a compact `LibrarySnapshot` (volume, id, size,
mtime, kind) sorted by (volume, id) so a re-scan is a cheap O(n) merge-diff.
The preview also asks the Room journal for the fast path: files already
`done` or `skipped` under the current policy with unchanged path, size and
mtime become skipped instead of being promised again (ADR 0011).

**Plan.** `Planner` asks `SavingsEstimator` — pure Kotlin, metadata only, no
encoding — what each candidate would weigh after compression: a monotonic
rate/quality curve for images, bpp × resolution × fps plus an AAC audio budget
for video. PDFs get a deliberately conservative flat reduction (15 % in Space
saver, 30 % in Super saver, ADR 0012) because the preview cannot cheaply know
how much of a document is raster images. Apply the policy guards (≥10 %
saving, ≥512 KB, ADR 0003). Produce
an ordered list plus a headline number: "3.8 GB reclaimable". The order puts
small images first (fast wins, good progress) and videos last (heat); the
preview list shows the biggest predicted wins first.

**Confirm.** The user sees the number, the mode, how many photos, PDFs and
videos will be compressed and what will not be touched. Super mode adds an
explicit acknowledgement; replacing originals in place is stated plainly.
Videos whose container changes to `.mp4` are listed with their new names before
the run starts (ADR 0005, 0017). Since v0.5.1 the dialog also offers the
off-by-default exact-duplicate pass and its optional map (ADR 0015).

**Execute.** A foreground `dataSync` service owns the run and processes one
file at a time in planner order (images smallest first, then PDFs, then videos
last because video encoding produces the most heat). Per file: journal
`encoding` → mark MediaStore row pending (same path) → encode to the hidden
temp file → fsync → verify → copy/embed metadata → fsync → atomic rename →
delete the old name when the extension changed → reconcile MediaStore →
journal `done` → plan the next file. Hooks keep a provider failure from
aborting the file move (ADR 0011).

- Images: verified by full decode, dimensions and ≥10 % smaller; `.webp`
  extension changes are shown in the preview.
- PDFs: PDFBox-Android recompresses embedded raster images, `PdfRenderer`
  verifies pages and size, and the filename stays the same (ADR 0012).
- Videos: Media3 `Transformer` over hardware `MediaCodec` writes an MP4
  (H.264 default, HEVC optional in Advanced) capped in resolution, frame rate
  and bitrate; audio is copied when MP4 can carry it, otherwise AAC. MP4/M4V
  keep their path; other containers move to a collision-safe `.mp4` name shown
  in the preview. Verification scans every sample, checks duration within 1 %,
  displayed dimensions, codec and audio, first/last frames, the XMP marker and
  `mvhd` timestamps, and requires ≥10 % smaller. A sampled subset (every fifth
  video) and every HEVC output additionally decode five spread frames (ADR
  0017).

## Duplicate pass

When the user ticks **Remove exact duplicate copies** (off by default, ADR 0015),
the service does one extra phase before compression:

```
scan ──► plan ──► duplicate scan ──► verify keeper ──► unlink copies ──► compress
                         │                  │                │
                         │                  │                └─ MediaStore row first,
                         │                  │                   then file; journal row cleanup
                         │                  └─ size + mtime + full SHA-256 re-check
                         └─ size buckets ──► full SHA-256 per collision
```

Only byte-for-byte copies are grouped. The keeper is the oldest known
`DATE_MODIFIED`, then shortest path, then lexical path, then storage identity.
The optional map under `Documents/Small Light/` is preflighted before the first
delete, written with the planned group before its copies are unlinked, and
rewritten with the actual result after the group. If the map cannot be written,
duplicate deletion is refused or stopped; a map may over-report a failed
removal, never silently omit a successful one. Removed paths are filtered out of
the compression work and their journal rows are deleted.

## Big Light

A separate `dataSync` service (`EnhanceService`) runs only over files the user
picked through the system document picker (ADR 0013). It does not scan, does
not write to the source and does not use the journal: per file it decodes the
picked URI, enhances it in 512 px tiles with the bundled FEQE model through
LiteRT, encodes a quality-95 JPEG and saves it as
`Pictures/Small Light/<name>-big-light.jpg`. The manager (`EnhanceRunManager`)
mirrors `CompressionRunManager`; thermal/battery pauses and Cancel work the
same way.

**Interruption.** Pause/cancel from the notification or the app card. They
take effect between files: a file that started finishes its atomic replace.
For a long video encode, the video engine's watchdog polls the same pause/cancel
guards every 750 ms, cancels the `Transformer` cleanly, discards the temp and
lets the service wait and retry the same file (or stop on cancel). A cancelled
run keeps finished files and leaves the rest for the next run. Process death
ends the run (`START_NOT_STICKY`); the next start sweeps `encoding` rows and
stale temp files before scanning, finishing or retrying as the disk shows.

**Thermal and power.** Pure `RunGuards`: pause at `THERMAL_STATUS_SEVERE` or
above, resume automatically at `THERMAL_STATUS_LIGHT` or below. Pause below
15 % battery unless charging, resume when charging or at 15 %. On API < 29
thermal status is unavailable and the guard is inert. No wake lock is held;
the UI asks the user to keep the phone idle while a run is active.

## MediaStore reconciliation

The file on disk and the row in `MediaStore` are two records of the same thing,
and they must not diverge — a mismatch shows up as a grey thumbnail or a
duplicate in the gallery.

1. Same path: set `IS_PENDING = 1` on the existing row just before the rename.
2. Rename the file on disk.
3. Clear `IS_PENDING = 0`, then update `SIZE`, `DATE_MODIFIED`, `MIME_TYPE`,
   `WIDTH`/`HEIGHT` and (for video) `DURATION`. `DATE_TAKEN`, `DATE_ADDED`,
   bucket and relative path keep their values.
4. If the row is missing or the update affects zero rows, tell
   `MediaScannerConnection` to rebuild it and surface a warning.

Extension changes (`.jpg`/`.png` → `.webp`, or a non-MP4 video container →
`.mp4`) cannot update in place: a new row is inserted with the old row's
`DATE_TAKEN`/`DATE_ADDED`, bucket/relative path and the new `MIME_TYPE`, then
the old row is deleted; if the insert is refused the scanner rebuilds the row
and the result carries a warning. The confirmation dialog and the result both
account for this, and the journal row moves to the new path. The same-path
video hook clears `IS_PENDING` on the old row if the encode is skipped or
fails.

## Threading

- `Dispatchers.IO` for filesystem and MediaStore reads (the scanner is one
  query per collection per volume). Planning runs on `Dispatchers.Default`.
- A 1.2 s debounce coalesces `ContentObserver` bursts; silent rescans diff
  the snapshot before touching the UI, and never replace good numbers with an
  error state.
- One run at a time, serially on `Dispatchers.IO` inside the service. Hardware
  codecs do not like two jobs at once on mid-range SoCs, and serial execution
  keeps thermal behaviour predictable.
- `CompressionRunManager` holds the live run state in a `StateFlow` shared by
  the service and the UI; control requests are simple flags checked at file
  boundaries. It is not persisted — the journal is.
- The journal is persistent mutable state written through Room; `sweepInterrupted`
  runs at the start of every service run before anything else touches files.

## Diagnostics

Developer mode (ADR 0016) is a local, opt-in recorder. `DiagnosticsRecorder`
keeps the last plan snapshot, compression/Big Light runs, events, per-file
outcomes, duplicate groups, self-checks and sanitised exceptions in process
memory. `DiagnosticsReporter` renders one `ReportModel` to deterministic JSON
(`ReportJson`) and Markdown (`ReportMarkdown`) under
`Documents/Small Light/reports/`. Auto-save, when enabled, runs after the run is
finalised and cannot turn a successful run into a failed one. There is no
network path, and exception messages/traces have absolute paths replaced with
`<path>`.

## Error taxonomy

Every failure gets a code, shown in the report and used for retry policy:

| Code | Meaning | Retry |
| --- | --- | --- |
| `decode_failed` | Source could not be read | no |
| `encode_failed` | Encoder rejected the job | once, then no |
| `verify_failed` | Output did not decode or shrank too little | no |
| `no_savings` | Output would not be ≥10 % smaller | no, mark efficient |
| `permission_denied` | Write access lost mid-run | no, stop run |
| `no_space` | Not enough free space for temp + output | no, stop run |
| `metadata_failed` | Metadata could not be carried over | no |
| `unsupported_format` | Format/codec not available on this Android version | no |
| `already_compressed` | Marker or journal says already done | no |
| `missing_source` | Source disappeared after the scan | no |
| `source_changed` | Size or mtime no longer match the scan | no |
| `replace_failed` | Atomic move refused or failed | no |
| `media_store_stale` | Provider refused reconciliation (warning, file safe) | scanner retry |
| `cancelled` | User stopped | no |
| `thermal_pause` | Device too hot | resume later |

Big Light failures are reported per file in the result card (missing source,
decode failure, enhancement failure) and never touch the original; there is no
journal entry for them.

## Storage model

`FileStore` abstracts the two worlds we might live in:

- `DirectStore` — raw paths under `/storage/emulated/0`, requires All-files
  access (ADR 0004). This is what v1 ships.
- `SafStore` — `DocumentFile` trees, no in-place guarantee, writes to a chosen
  output folder. Not in v1; the interface exists so the UI can explain the
  difference instead of crashing.

## Network and assets

No INTERNET permission, no analytics, no upload (ADR 0014). The Big Light
model is 196 KiB and bundled. Codec/parser libraries are build-time
dependencies only. If a future model is large enough to download, it must be
pinned by SHA-256, user-visible, and the only permission added will be
`INTERNET`.

## Settings

Most Advanced controls (image sliders and the preview switches) are still local
Compose state in this build. Three choices persist in `SharedPreferences`:
developer mode and report auto-save (`DeveloperSettings`, ADR 0016), and the
video codec H.264/HEVC (`CompressionSettings`, ADR 0017) because the planner
preview and the service run must agree on it and it changes `policyId`. A
versioned settings model with export/import is planned for v0.7; when it
lands, these flags join it and DataStore can be introduced once for all
settings.
