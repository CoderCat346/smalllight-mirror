# 0006 — PDFs: recompress the pictures inside, nothing else

Status: accepted
Date: 2026-12-20

## Context

PDFs are usually the largest documents on a phone, and most of their weight is
raster images: scans at 300–600 DPI, photos pasted into reports. Re-encoding
those images at screen resolution typically saves 40–80 %.

But a PDF is a container of structured content. Rewriting text, fonts, vectors
or page geometry risks breaking layout, selectable text, links and forms.
Ghostscript, the usual tool for this, is AGPL — incompatible with ADR 0007 —
and awkward to cross-compile for Android.

## Decision

Use PDFBox-Android 2.0.27.0 and touch **only raster image XObjects**:

- Downsample images whose effective resolution exceeds 150 DPI.
- Re-encode as JPEG q 75 (or keep PNG for images with transparency).
- Leave text, fonts, vectors, annotations, links, forms and page boxes exactly
  as they are.
- Skip entirely: encrypted PDFs, digitally signed PDFs (any rewrite invalidates
  the signature), PDF/A documents, and files where no image is larger than
  200 KB.
- Discard the result unless it reopens, keeps its page count, still has images
  on every page, and is at least 10 % smaller.

PDF handling can be switched off completely in Advanced; it is the riskiest
engine and the one most likely to surprise a user.

## Consequences

- Large, honest savings on scanned documents — the common case.
- Text-heavy PDFs (contracts, ebooks) barely shrink and are reported as
  "already efficient" rather than churned.
- Some PDFs use image filters PDFBox cannot rewrite safely; those are skipped,
  not forced.
- The engine is pure Java, so it is testable on the JVM with fixture PDFs —
  a real advantage over the other two engines.

## Alternatives considered

- **Ghostscript** — best results, AGPL licence, large native dependency, and
  cross-compiling it on this host is its own project.
- **Full document re-write (qpdf-style linearisation)** — saves a few percent,
  not worth the risk of touching structure.
- **Skip PDFs entirely** — simpler and safer, but leaves the biggest wins on
  the table for users who scan documents. Rejected by the product owner.
