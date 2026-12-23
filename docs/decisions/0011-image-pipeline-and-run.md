# 0011 — Image pipeline, journal and the foreground run

Status: accepted
Date: 2026-12-21

## Context

v0.3 is the first milestone that writes to the user's files. The pieces that
already exist are pure rules (policy, planner, estimator, paths, fingerprints,
markers) and the read-only MediaStore scan. What is missing is the machinery
that turns a plan into safe, resumable work:

- An image encoder that produces WebP without shipping a codec library.
- A replace pipeline that never exposes a half-written file.
- A persistent record so a restart does not recompress outputs or trust a
  half-finished move.
- A run that keeps going while the user leaves the app, can be paused and
  cancelled, and does not cook the phone.
- MediaStore rows that follow the bytes when the extension changes.

The product promise is one button and a true number; the failure mode is data
loss. Every decision below is subordinate to those two constraints.

## Decision

### 1. Images use platform codecs, one file at a time

`ImageEngine` decodes with `BitmapFactory` (bounds first, then subsampled), bakes
EXIF orientation into the pixels, scales to the policy target, and encodes WebP
with `Bitmap.compress`:

- JPEG/WebP/HEIC/AVIF sources become lossy WebP at the policy quality.
- PNG sources become **lossless** WebP only on API 30+; below that the file is
  skipped with `unsupported_format` rather than silently switching to lossy.
- HEIC and AVIF are accepted only where the platform can decode them
  (`Policy.canDecodeHeic` / `canDecodeAvif`).

No native library and no Rust: the platform encoder is already installed, keeps
the APK small, and its quirks are caught by verification. The output name is
the source name with a `.webp` extension; if that path is taken, `-1`, `-2`, …
is appended. A `.webp` source keeps its own path. The new name is shown in the
confirmation dialog before the run.

### 2. Safe replace keeps its existing order and gains MediaStore hooks

The pipeline from ADR 0005 is implemented literally:

```
encode → <dir>/.<name>.smalllight.tmp
  → fsync
  → verify: full decode, dimensions equal the plan, ≥10 % smaller
  → copy metadata (ExifInterface; orientation set to NORMAL)
  → fsync again, preserve the source mtime
  → atomic rename in the same directory
  → delete the old name if the extension changed
  → reconcile MediaStore
  → journal the result
```

`ImageFileProcessor.ReplaceHooks` lets the data layer set `IS_PENDING = 1` on a
same-path row immediately before the rename and clear it after, including on
failure. Hooks are best effort: a provider failure never blocks or undoes the
rename, because the file move is the data-safe part.

For an extension change the old row is left visible until the new file exists,
then a new row is inserted with the old `DATE_TAKEN`/`DATE_ADDED` and the old
row is deleted. If the provider refuses, the reconciler asks
`MediaScannerConnection` to rebuild the row and reports a warning; the file is
already safe.

### 3. Idempotency has three layers, cheapest first

1. **Planner filter** — `JournalRepository.handledPaths` reads `done` and
   `skipped` rows for the current `policyId` and matches them by path, size and
   mtime. Already handled files become `Skip(AlreadyEfficient)` and never enter
   the eligible list or the run. This is a batch query, not a per-file hash.
2. **Journal fast path** — before touching a file the run repeats the same
   path+size+mtime check (`findHandled`).
3. **Embedded marker** — outputs carry `smalllight/v1;<originalBytes>;<policyId>`
   in XMP. The engine refuses a file whose marker matches the exact policy. If
   the source already has an XMP packet, that packet is preserved instead of
   injecting ours; the journal still protects the file.

The identity path (hash of the first and last MiB) remains available for files
that were moved or renamed outside the app. It is deliberately not used by the
preview: hashing a library on every scan would be slow and the common case is a
stable path.

A changed policy (Space saver ↔ Super space saver) has a different `policyId`,
so outputs of the other mode are not treated as done. That is intentional: the
user asked for the other trade.

### 4. The journal is a Room table keyed by volume + path

One row per touched file: `key`, `volume`, `path`, `originalPath`,
`targetPath`, `fingerprint`, sizes and mtimes before/after, `policyId`,
`status`, error code/message, `updatedAt`. Statuses are `encoding`, `done`,
`skipped`, `failed`. The row moves to the new key when the extension changes.

`encoding` is written before the encode starts. On the next service start
`sweepInterrupted` handles the three possible states:

- temp exists and source exists → delete the temp, drop the row, retry later;
- the new target exists → delete a stale source, finish the row as `done`;
- the same-path rename already happened → drop the row; the marker confirms it.

Room 2.8.5 with KSP is used because it gives compile-time queries and a single
small database; the schema is not exported yet (version 1, no migration owed).
The journal is an optimisation and crash aid, not the source of truth: losing
it means files are rescanned, never that bytes are lost.

### 5. A `dataSync` foreground service owns the run

`CompressionService` is started from Home after confirmation, shows a
low-importance progress notification, and processes images in planner order
(smallest first) one at a time. There is no second worker: hardware codecs and
thermal behaviour do not tolerate parallel encodes on mid-range phones.

- **Pause/cancel are between files.** A file that has started always finishes
  its atomic replace; cancelling only prevents the next file.
- **Thermal guard:** pause at `THERMAL_STATUS_SEVERE` or above, resume
  automatically at `THERMAL_STATUS_LIGHT` or below. On API < 29 there is no
  thermal status and the guard is inert.
- **Battery guard:** pause below 15 % when not charging; resume when charging
  or at/above 15 %. Unknown battery data never blocks.
- **Notification actions:** Pause/Resume (Resume only for a user pause; safety
  pauses clear themselves) and Cancel. The in-app card mirrors the same state.
- **No wake lock.** The service does not hold the CPU awake; the UI asks the
  user to keep the phone idle and awake. This is the conservative choice until
  throughput and doze behaviour are measured on the device matrix.
- **START_NOT_STICKY.** The system does not silently restart a run. The journal
  makes the next explicit start safe.

The manager (`CompressionRunManager`) is a process-wide `StateFlow` of
`Idle/Starting/Running/Finished` plus control flags. State does not survive
process death by design; the journal does.

### 6. v0.3 compresses images only and says so

At v0.3 videos and PDFs appear in the estimate and the preview (the planner is
shared), but the run filters to `MediaKind.Image`. The confirmation dialog
shows the number of photos, warns that originals are replaced and cannot be
restored, asks the user to leave the phone alone, and states that videos and
PDFs are not changed yet. The result dialog reports photos compressed, skipped
and failed, plus any warning. Since v0.4 PDFs and since v0.6 videos join the
same run (ADR 0012, 0017).

## Consequences

- Early runs were not a "clean everything" run: videos and PDFs waited for
  their engines (v0.4, v0.6), and the UI was explicit about it.
- A photo's filename changes to `.webp` unless it was already WebP. MediaStore
  rows are recreated with the preserved dates, but other apps that cache paths
  may briefly see a missing old path.
- The 10 % verification floor means some encodable photos are deliberately
  skipped as `no_savings`; that is the product promise, not a bug.
- `dataSync` has a 6 h/24 h budget on Android 15+. The guard is not needed for
  photo runs yet; long video runs will need batching in a later milestone.
- Journal v1 has no migration. Changing the schema requires a version bump and
  a migration (or a deliberate database reset) before release.
- Preserving a source's existing XMP means our marker is not present on those
  files; the journal carries the idempotency for them.
- MediaStore reconciliation can be asynchronous when the provider refuses
  (`MediaScannerConnection`). The gallery may take a moment to show the new
  row; the file itself is already consistent.

## Alternatives considered

- **Bundle libwebp / Rust** — better control of quality and speed, but a second
  toolchain, a larger APK and licence surface for a first engine. ADR 0001 and
  0002 already chose platform codecs; revisit only if verification failures
  show the platform encoder is not good enough.
- **Keep `.jpg` and write WebP bytes into it** — keeps paths stable but lies
  about the format and breaks apps that trust extensions. Renaming to `.webp`
  is honest, and MediaStore is updated.
- **Backup original for N days** — real undo, but doubles storage on the
  phones that most need space (ADR 0005 rejects it).
- **Hash every file in the preview** — accurate identity, unacceptable scan
  cost; the journal fast path covers the normal case.
- **Run in a `WorkManager` job instead of a foreground service** — better
  survival, but less direct user control over pause/cancel and a notification
  story that is harder to make honest during a foreground session. Scheduled
  runs are a v0.7 concern.
- **Hold a partial wake lock for the whole run** — would keep the CPU awake but
  fights the "phone stays usable" principle and hides thermal/battery costs.
  The current build asks the user to keep the phone idle instead.
- **Compress all kinds in one pass now** — would ship unverified video/PDF
  paths just to match the estimate. The UI would then lie about what the button
  does. Images first, with an explicit note.
