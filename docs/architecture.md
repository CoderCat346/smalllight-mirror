# Architecture

## Shape

```
┌──────────────────────────────────────────────────────────────┐
│ ui/            Compose screens, view models, navigation       │
├──────────────────────────────────────────────────────────────┤
│ service/       Foreground service, notifications, scheduling  │
├──────────────────────────────────────────────────────────────┤
│ core/          Policy · Planner · Savings estimator · Journal │
│                Pure Kotlin. No android.* file APIs.           │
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
`*.smalllight.tmp`) and files below 512 KB. Build a compact `LibrarySnapshot`
(volume, id, size, mtime, kind) sorted by (volume, id) so a re-scan is a cheap
O(n) merge-diff. Content fingerprints and the persistent cache arrive with the
Room journal in v0.3 (ADR 0003, 0010).

**Plan.** `Planner` asks `SavingsEstimator` — pure Kotlin, metadata only, no
encoding — what each candidate would weigh after compression: a monotonic
rate/quality curve for images, bpp × resolution × fps plus an AAC audio budget
for video. PDFs are `EstimatePending` until the PDF engine can predict them
(ADR 0006). Apply the policy guards (≥10 % saving, ≥512 KB, ADR 0003). Produce
an ordered list plus a headline number: "3.8 GB reclaimable". The order puts
small images first (fast wins, good progress) and videos last (heat); the
preview list shows the biggest predicted wins first.

**Confirm.** The user sees the number, the mode, and what will not be touched.
Super mode adds an explicit acknowledgement.

**Execute.** A foreground service (`dataSync`) owns the run. One worker, one
file at a time. Per file: journal `encoding` → engine → verify → metadata →
rename → MediaStore → journal `done`.

**Interruption.** Pause/cancel from the notification or the app. Cancel keeps
finished files, discards the current temp file. Process death resumes from the
journal on next launch, after sweeping stale temp files.

**Thermal and power.** Pause at `THERMAL_STATUS_SEVERE`, resume at
`THERMAL_STATUS_LIGHT`. Pause below 15 % battery unless charging. Optional
"only while charging". Never hold a wake lock longer than needed to finish the
current file.

## MediaStore reconciliation

The file on disk and the row in `MediaStore` are two records of the same thing,
and they must not diverge — a mismatch shows up as a grey thumbnail or a
duplicate in the gallery.

1. Set `IS_PENDING = 1` on the existing row before the rename.
2. Rename the file on disk.
3. Update the row: `SIZE`, `DATE_MODIFIED`, `MIME_TYPE`, `WIDTH`/`HEIGHT`,
   `DURATION` where relevant, `IS_PENDING = 0`. `DATE_TAKEN`, `DATE_ADDED`,
   `BUCKET_ID` and `RELATIVE_PATH` are preserved.
4. If the update affects zero rows, insert a new row with the preserved values
   and delete the stale one.

Extension changes (`.jpg` → `.webp`) require a new row rather than an update;
the planner flags those before the run so the user is not surprised.

## Threading

- `Dispatchers.IO` for filesystem and MediaStore reads (the scanner is one
  query per collection per volume). Planning runs on `Dispatchers.Default`.
- A 1.2 s debounce coalesces `ContentObserver` bursts; silent rescans diff
  the snapshot before touching the UI, and never replace good numbers with an
  error state.
- One dedicated single-thread dispatcher for encoding (v0.3+). Hardware
  codecs do not like two jobs at once on mid-range SoCs, and serial execution
  keeps thermal behaviour predictable.
- The journal is the only shared mutable state, and it is written through Room
  transactions.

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
