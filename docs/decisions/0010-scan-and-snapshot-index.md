# 0010 — Scanning, snapshot index and change detection

Status: accepted
Date: 2026-12-20

## Context

v0.2 needs a read-only pass that says how much space could be reclaimed
without writing a byte. That requires reading the library quickly, staying
correct when MediaStore changes underneath us, and keeping the scan logic
testable off-device.

Constraints we hit on Android 26–37:

- There is no single typed collection covering all three kinds. Images and
  videos have typed collections (`MediaStore.Images`, `MediaStore.Video`);
  PDFs only appear in `MediaStore.Files`.
- Shared storage is not the only volume: SD cards have their own volume name,
  and row `_ID`s are unique only within a volume, not across volumes.
- `DATA` (absolute path) is deprecated but remains the only way to get raw
  paths for in-place work under All-files access (ADR 0004).
- Media apps write to MediaStore constantly while the user is elsewhere;
  a plan can go stale before the user comes back to confirm it.
- The product owner pointed us at
  [quick-search](https://github.com/teja2495/quick-search) as a reference for
  indexing. Its `FileNameIndex` keeps a compact in-memory index over
  MediaStore rows using parallel primitive arrays, rebuilds/updates on
  `ContentObserver` invalidation, and is optimised for search (names, ranking,
  fuzzy matching).

## Decision

1. **Scan per volume through typed collections.** On API 29+ iterate
   `MediaStore.getExternalVolumeNames()`; on API 26–28 use `external`. Query
   `Images`, `Video`, and `Files` (for PDF rows only) for each volume. A
   failing PDF query on one volume is tolerated; image/video failures are not
   silently swallowed. Exclude `/Android/data/`, `/Android/obb/` and our own
   `*.smalllight.tmp` files at scan time; MediaStore already hides `.nomedia`
   trees.
2. **Keep full candidate rows in memory for the plan; keep a compact
   snapshot for change detection.** `LibrarySnapshot` is parallel arrays
   (volume, id, size, mtime, kind) sorted by (volume, id), with an O(n)
   merge-diff that reports added/changed and removed keys. This borrows the
   *shape* of quick-search's index — primitive arrays, cheap to build — not
   its search logic; we do not need names or ranking for a snapshot.
3. **Treat a row as changed when size, mtime or kind differs.** The scanner is
   read-only; the plan is pure Kotlin (`Planner` + `SavingsEstimator`) and runs
   off the main thread on `Dispatchers.Default`.
4. **Watch the collections, debounce, and re-plan silently.** `HomeViewModel`
   registers `ContentObserver`s on the files/images/video collections. A
   change sets a dirty flag; a 1.2 s debounce re-scans, diffs against the last
   snapshot, and only replaces the visible plan when the delta has changes.
   Background failures never replace good numbers with an error state.
5. **Defer fingerprints and the persistent cache to the journal (v0.3).**
   Content hashing only pays for itself once we have something to compare it
   against across launches (ADR 0003) — the Room journal. For now a process
   restart rescans; the first scan is the cost, later in-process rescans are
   diff-only.

## Consequences

- No Room schema exists yet; the snapshot is process-local. Reinstalling or
  restarting loses the plan and rescans.
- Multi-volume libraries (SD cards) are handled correctly from day one: the
  same row id on two volumes is two rows.
- The estimate is a metadata-only heuristic: an exponential rate/quality curve
  for images and bpp × resolution × fps + an AAC audio budget for video. It is
  monotonic and guarded (≥10% saving, ≥512 KB, skip-already-efficient), and
  PDFs show as pending until the PDF engine can predict size (ADR 0006).
- Once engines land, `tests/fixtures` becomes the calibration set for the
  estimator; until then the numbers are honest estimates, not promises.
- Silent rescans can still read a large MediaStore on a huge library; the
  debounce and diff keep the common case cheap. Measuring this on device is an
  explicit v0.2 device-matrix item.

## Alternatives considered

- **One query over `MediaStore.Files` for everything** — simpler SQL, but
  files-collection columns differ across API levels and OEM providers, and
  type filtering gets fuzzier. Typed queries keep columns predictable.
- **Persist the snapshot in Room now** — premature: no journal yet, and a
  second migration surface before the engine exists. The snapshot grows into
  or sits beside the journal in v0.3.
- **Hash every file during scan** — reads the whole library; far too slow for
  the first run and unnecessary for a read-only estimate (ADR 0003 rejects
  full-file hashing for the same reason).
- **Copy quick-search's index wholesale (names, fuzzy ranking, visibility
  rules)** — solves a search problem we don't have; would add weight and
  ranking logic with no user-facing search in Small Light.
