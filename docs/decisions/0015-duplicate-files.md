# 0015 — Duplicate files: opt-in exact copies and a removal map

Status: accepted
Date: 2026-12-21

## Context

Compression usually saves 30–80 % of a file, but an exact copy left behind by a
camera import, a messenger or a "save as" costs 100 %. On phones with years of
photos, duplicate copies often free more space than re-encoding everything.

Two facts make this dangerous to automate:

- **Some copies are intentional.** A photo kept in `DCIM` and in a project
  folder may be the same bytes but two different user decisions. Removing one
  without asking would be data loss in the user's terms even though the bytes
  survive.
- **Visual similarity is not identity.** Two photos that look alike may differ
  in the pixels the user cares about. Metadata-only matches (same capture time,
  same dimensions) are even weaker.

The user therefore asked for duplicate removal to be a separate, off-by-default
choice in the confirmation dialog, with an optional text map of what was
removed.

## Decision

### 1. Exact byte-for-byte copies only

`DuplicateFinder` groups scanned media by **size**, then hashes the **full
content** of every same-size candidate with SHA-256 (`size:hex`). A group exists
only when at least two files have the same full hash.

The sampled `FileFingerprint.compute` (first/last MiB, ADR 0003) is never used
for deletion: a middle-byte difference must not be mistaken for identity.

Zero-byte files, missing files and files that fail to read are ignored, not
treated as duplicates. The scan is cancellable between files and reports
progress as `checked / total` collision candidates.

### 2. One deterministic keeper per group

The retained copy is chosen by:

1. oldest known modified time (`DATE_MODIFIED`); unknown/zero sorts last;
2. shortest path;
3. lexical path;
4. storage volume, then MediaStore row id as the final tie-break.

The rule is visible in the preview ("Keep …") and a rerun chooses the same copy.
Groups are ordered by bytes reclaimed (largest first), then kept path.

### 3. Off by default, every run

The plan confirmation dialog has a **Remove exact duplicate copies** checkbox,
unchecked on every opening. Checking it lazily starts the duplicate scan with
progress; unchecking cancels it and clears the preview. No hashing happens
during the normal scan or preview.

The optional **Save a list of removed locations (.txt)** checkbox is disabled
until duplicate removal is checked and is also unchecked by default.

### 4. Duplicates run before compression

`CompressionService` runs the duplicate pass first, after the plan is built and
before the compression loop. Paths removed as duplicates are filtered out of the
compression work, so a deleted file is never also compressed. A duplicate copy
that survives (because it was not exact, or deletion failed) remains eligible
for compression.

The run's counters keep duplicate work separate from compression savings:
`duplicatesRemoved`, `duplicateBytesFreed`, and the compression
`bytesSaved`. The summary shows both. A stale journal row for a removed path is
deleted (`JournalRepository.removePath`) so a later file at the same path is not
mistaken for already handled.

### 5. Verification immediately before deletion

For each group the kept file is re-checked (exists, size, full hash) before any
copy is touched. For each duplicate, immediately before deletion:

- the file still exists;
- its size matches the scan and the group;
- its modified time has not moved beyond the existing 2 s tolerance;
- its full SHA-256 still matches the group hash.

A mismatch skips that copy with a warning; it is never deleted on a stale scan.
Cancellation and thermal/battery pauses are honoured between copies. A file
that has been verified and is being unlinked always finishes that operation.

### 6. MediaStore-aware removal

`MediaStoreReconciler.deleteDuplicate` deletes the provider row first so
galleries drop the item immediately, then unlinks the file. If the provider
refuses but the file is gone, the result carries a warning and the run
continues; a stale row is not a reason to keep the bytes. If the file cannot be
unlinked, the copy is reported as failed and nothing else is claimed.

### 7. Optional map under `Documents/Small Light/`

When requested, the map is
`Documents/Small Light/duplicate-map-YYYYMMDD-HHMMSS.txt` (device-local time).
Each block lists:

```
Kept: /absolute/path/to/surviving-copy
Removed:
  /absolute/path/to/removed-copy
Identity: <size>:<sha256>
```

The map is written with the same atomic temp + fsync + rename helper as other
outputs (`LocalFiles.writeTextAtomic`).

- **Preflight:** an empty map is written before the first deletion. If that
  write fails, duplicate removal is refused entirely and the run says so.
- **Before each group:** the group's planned removals are written first, so a
  crash mid-group cannot leave removed paths unrecorded.
- **After each group:** the map is rewritten with the copies that were actually
  removed (failed/skipped copies are dropped from the block).
- **If a rewrite fails:** no further duplicates are removed; the last written
  map is kept and the run warns. It may over-report a failed removal, never
  silently omit a successful one.
- Newlines and carriage returns in paths are flattened to spaces so the block
  format cannot be forged by a filename.

The map is a record, not a backup. It does not contain file contents and cannot
restore anything.

## Consequences

- Users who keep deliberate copies are unaffected: the box starts unchecked and
  the feature is never part of the default flow.
- Duplicate removal is irreversible. The confirmation dialog states this next
  to the checkbox; the map is the only after-the-fact trace.
- The duplicate scan reads every byte of every same-size collision, which can
  take a while on a large library. It only runs when requested, has progress,
  and can be cancelled.
- The pass adds no new dependency: JDK `MessageDigest`, `java.io.File` and the
  existing MediaStore bridge.
- The map lives in shared Documents, so it is visible without ADB and survives
  uninstalling the app.

## Alternatives considered

- **Perceptual/visual duplicates.** Rejected for v0.5.1: it would delete files
  that are not identical, which is a much harder promise to explain and to
  verify. Could become a separate opt-in "similar photos" review screen.
- **Metadata-only duplicates (same date/size/dimensions).** Rejected: different
  bytes can share all of that.
- **Always-on duplicate removal.** Rejected by the user: some copies are
  intentional.
- **Moving duplicates to a trash folder instead of deleting.** Safer, but it
  does not free space until the user empties it, and the app has no backup
  promise (ADR 0005). The map gives traceability without pretending to be undo.
- **Updating the map only at the end of the run.** Rejected: a crash or cancel
  would leave removed files unrecorded.
- **One map file per group.** Rejected: too many files and harder to read.
