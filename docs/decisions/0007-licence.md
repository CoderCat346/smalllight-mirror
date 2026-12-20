# 0007 — MIT licence

Status: accepted
Date: 2026-12-20

## Context

farba publishes small tools under permissive terms; F-Droid accepts any
OSI-approved licence. The app bundles no copyleft code today (Media3 and
PDFBox are Apache-2.0, Compose is Apache-2.0).

## Decision

MIT, copyright farba, 2026.

## Consequences

- Anyone may reuse the code, including in closed products. That is accepted.
- **Constraint on future dependencies:** linking GPL code (notably FFmpeg with
  x264/x265) would force the whole app to GPL-3.0 and contradict this ADR. If
  FFmpeg is ever added, it must be an LGPL build, dynamically linked, with the
  required notices — or this ADR must be superseded deliberately.
- HEVC encoding is performed by the device's own codec, licensed with the
  device; we ship no patent-encumbered encoder ourselves.
- Third-party notices are generated into the About screen from the resolved
  dependency graph, so the licence text cannot drift from reality.
