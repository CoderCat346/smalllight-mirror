# 0003 — Knowing a file was already compressed

Status: accepted
Date: 2026-12-20

## Context

Re-running a compression pass over the same library must not re-encode files
that were already compressed: quality only goes down, time is wasted, and a
second pass on an already-small file can *grow* it. We need identity that
survives renames, moves, reboots, app reinstalls, and files copied off the phone
and back.

The naive answer — rename to `photo_compressed.jpg` — is actively harmful:
media apps show the mangled name, some apps key caches on filename, repeated
runs append suffixes, and a copied file loses the marker the moment anyone
renames it.

## Decision

Three independent layers, cheapest first:

1. **Journal (Room).** One row per processed file: volume, relative path,
   content fingerprint, size before/after, policy id, status, timestamps.
   - *Fast path:* same volume + path + size + `mtime` → skip without hashing.
   - *Identity path:* content fingerprint = size + BLAKE3/SHA-256 of the first
     and last 1 MiB. A file that moved or was renamed is still recognised;
     a different file at the same path is not.
2. **Embedded marker.** Written into the output file itself, invisible to
   galleries:
   - JPEG: EXIF `UserComment`
   - PNG/WebP: XMP packet (`smalllight:compressed`)
   - MP4/M4A: `©cmt` / `comment` metadata atom
   - PDF: `Info` dictionary key `/SmallLight`
   - Value format: `smalllight/v1;<originalBytes>;<policyId>`.
   Markers survive copying the file to a PC and back, which the journal cannot.
3. **Policy guards.** Independent of any record, skip when:
   - estimated savings < 10 % of current size;
   - the file is already at or below the target bitrate for its resolution and
     duration (video), or below ~1.5 bits/pixel (images);
   - file is smaller than 512 KB;
   - extension is in the never-touch list (archives, APKs, already-lossy audio,
     RAW/DNG, SVG, fonts);
   - a marker from the same policy id is present.

Force re-compression is available only as an explicit Advanced action, with a
warning that quality will degrade.

## Consequences

- First run is honest and fast; later runs are near-instant on an unchanged
  library.
- Journal loss is survivable: markers and guards still prevent obvious rework,
  and a rebuild pass is available in Advanced.
- Writing metadata costs a rewrite of some containers; for MP4 the `moov` atom
  is rewritten, which Media3 does as part of the encode anyway.
- Fingerprinting costs one read of ~2 MiB per file on the slow path. On a
  100k-file library that is seconds, not minutes, and it runs on the scan
  thread pool with backpressure.

## Alternatives considered

- **Filename suffix** — breaks app behaviour, ugly in galleries, trivially
  defeated by a rename, and cannot distinguish "compressed by us" from
  "compressed by WhatsApp".
- **Journal only** — lost on reinstall/clear-data, and blind to files that left
  the device.
- **Marker only** — cannot record failures, savings history, or pending work,
  and some formats have nowhere sensible to put metadata.
- **Content hash of the whole file** — correct but reads every byte of every
  file; too slow for a first scan on a full phone.
