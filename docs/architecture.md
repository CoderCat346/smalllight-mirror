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
│ engine/        VideoEngine · ImageEngine · PdfEngine          │
│                Each: encode(Job) → EncodedFile + verification │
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
for video. PDFs are `EstimatePending` until the PDF engine can predict them
(ADR 0006). Apply the policy guards (≥10 % saving, ≥512 KB, ADR 0003). Produce
an ordered list plus a headline number: "3.8 GB reclaimable". The order puts
small images first (fast wins, good progress) and videos last (heat); the
preview list shows the biggest predicted wins first.

**Confirm.** The user sees the number, the mode, how many photos will be
compressed and what will not be touched. Super mode adds an explicit
acknowledgement; replacing originals in place is stated plainly. In v0.3 the
dialog says videos and PDFs are estimated but not changed yet.

**Execute.** A foreground `dataSync` service owns the run and processes one
file at a time in planner order (images, smallest first). Per file: journal
`encoding` → mark MediaStore row pending (same path) → encode → fsync → verify
(full decode, dimensions, ≥10 % smaller) → copy metadata → fsync → atomic
rename → delete old name when the extension changed → reconcile MediaStore →
journal `done` → plan the next file. Hooks keep a provider failure from
aborting the file move (ADR 0011).

**Interruption.** Pause/cancel from the notification or the app card. They
take effect between files: a file that started finishes its atomic replace;
cancel keeps finished files and leaves the rest for the next run. Process
death ends the run (`START_NOT_STICKY`); the next start sweeps `encoding` rows
and stale temp files before scanning, finishing or retrying as the disk shows.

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
   `WIDTH`/`HEIGHT` (and `DURATION` for video later). `DATE_TAKEN`,
   `DATE_ADDED`, bucket and relative path keep their values.
4. If the row is missing or the update affects zero rows, tell
   `MediaScannerConnection` to rebuild it and surface a warning.

Extension changes (`.jpg`/`.png` → `.webp`) cannot update in place: a new row
is inserted with the old row's `DATE_TAKEN`/`DATE_ADDED`, then the old row is
deleted; if the insert is refused the scanner rebuilds the row and the result
carries a warning. The confirmation dialog and the result both account for
this, and the journal row moves to the new path.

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

## Storage model

`FileStore` abstracts the two worlds we might live in:

- `DirectStore` — raw paths under `/storage/emulated/0`, requires All-files
  access (ADR 0004). This is what v1 ships.
- `SafStore` — `DocumentFile` trees, no in-place guarantee, writes to a chosen
  output folder. Not in v1; the interface exists so the UI can explain the
  difference instead of crashing.

## Settings

DataStore, versioned, with defaults in one file (`SettingsDefaults.kt`) so
"reset to default" is a one-liner and the UI cannot drift from the engine.
Export/import is JSON with a schema version.
