# 0005 — Replacing originals safely

Status: accepted
Date: 2026-12-20

## Context

The app overwrites the user's only copy of a photo or video. A crash, a
truncated encode, a bug in a metadata path or an OEM encoder that produces an
undecodable file all end the same way: data loss. There is no cloud copy and,
by decision, no backup folder (it would double storage use, defeating the
purpose).

## Decision

Every file goes through one pipeline, and no step may be skipped:

```
encode to <dir>/.<name>.smalllight.tmp
  → fsync the temp file
  → verify (see below)
  → copy user metadata that the encoder drops
  → atomic rename over the original (same directory, same filesystem)
  → reconcile MediaStore
  → journal the result
```

**Verification, per type**

| Type | Checks |
| --- | --- |
| Image | Full decode succeeds; dimensions equal (or the expected downscale); no truncated stream; output ≥ 10 % smaller |
| Video | Container scans end-to-end without error (all samples readable); duration within 1 %; video track present with expected dimensions; first and last frames decode; output ≥ 10 % smaller |
| PDF | Reopens in PDFBox; page count unchanged; every page still has its images; output ≥ 10 % smaller |

Failure at any step: delete the temp file, leave the original untouched, record
the failure with a reason code. No automatic retry more than twice, and never
with a more aggressive policy than the one the user chose.

**Metadata that must survive**

- Images: EXIF orientation, GPS, capture date, maker notes where the format
  allows. Written back with `ExifInterface` after encoding.
- Video: rotation, creation time, and the file's `mtime`.
- MediaStore: the row is updated in place where possible (`IS_PENDING`), so
  `DATE_TAKEN`, `DATE_ADDED`, bucket and relative path keep their values and the
  gallery does not reshuffle. Where an in-place update is impossible, delete
  and insert with the preserved values.
- Filename never changes. Extensions change only when the container changes
  (e.g. `.jpg` → `.webp`), and that is shown in the preview before the run.

**Crash recovery**

- Temp files are named `.<original>.smalllight.tmp` and are swept on next
  launch (older than one hour, or any if the journal says the job died).
- The journal records `encoding` before the encode starts, so a resumed run
  knows to clean up rather than trust a partial file.
- A file whose journal row says `encoding` and whose original still exists is
  simply retried.

## Consequences

- The window in which a crash can lose data is one atomic `rename`, not the
  length of the encode.
- Verification costs a second read of the output. At ~30 MB/s on internal
  storage this is a few percent of encode time and worth every byte.
- Some OEM encoders produce files that decode on the phone but not elsewhere.
  Deep verification (decode N frames spread through the file) runs for a sample
  of files per run, and always for HEVC.
- Undo is a report, not a restore: once the rename happens, the original bytes
  are gone. The UI says this before the first run, in the confirm dialog, not
  buried in settings.

## Alternatives considered

- **Backup folder with N-day retention** — real undo, but temporarily doubles
  the space used, which contradicts the product promise and fails on phones
  that are already full (the exact phones that need this app).
- **Write to a new file and keep both** — same problem, plus duplicate gallery
  entries.
- **Trust the encoder** — the failure mode is silent corruption discovered
  weeks later. Not acceptable for other people's photos.
- **Verify by hash only** — proves the bytes were copied, not that they decode.
