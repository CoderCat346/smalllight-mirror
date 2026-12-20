# 0002 — Compression engines: MediaCodec, platform image encoders, PDFBox

Status: accepted
Date: 2026-12-20

## Context

The product compresses video, images and PDFs on-device. The obvious choice,
FFmpeg, changed shape in 2025: `arthenica/ffmpeg-kit` was retired on
2025-01-06 and its Maven artifacts were pulled on 2025-04-01. We verified that
`com.arthenica:ffmpeg-kit-*` now returns 404 from Maven Central. Surviving
options are community forks (`dev.ffmpegkit-maintained`, partly paid tiers;
`io.github.maitrungduc1410`, LGPL, FFmpeg 9) and the source-only FFmpegKitNext.
All of them mean 15–100 MB of native code, LGPL compliance work, and software
encoding that heats a phone.

Meanwhile Android ships hardware encoders. `MediaCodec` encodes H.264/HEVC on
dedicated silicon: several times faster than software x264, with a fraction of
the battery and thermal cost. For a "compress my whole library" app, that
difference is the product.

## Decision

- **Video:** Media3 `Transformer` 1.11.1 over `MediaCodec`.
  - Default output H.264 (plays everywhere); HEVC offered in Advanced for
    roughly 25–35 % smaller files at equal quality on devices that support it.
  - Resolution and bitrate capped, never upscaled. Audio stream copied when the
    container allows, re-encoded to AAC only when it does not.
  - Exotic containers/codecs (some MKV/AVI, MPEG-2, etc.) are **skipped** and
    reported, not forced through a software encoder.
- **Images:** `ImageDecoder` → downscale → platform encoder.
  - Photos → WebP lossy (q 80 space saver, q 60 + 2048 px cap super saver).
  - PNG screenshots → WebP lossless where the platform provides it (API 30+),
    otherwise skipped.
  - HEIC decode needs API 28+, so HEIC on API 26–27 is skipped.
- **PDF:** PDFBox-Android 2.0.27.0, recompressing **embedded raster images
  only** (downsample to 150 DPI, JPEG q 75). Text, vectors, fonts and
  annotations are copied untouched. See ADR 0006.
- **No FFmpeg in v1.** It returns in a later version, behind a feature flag, if
  users report formats we cannot handle.

## Consequences

- Small APK, no LGPL obligations, hardware speed, low heat.
- Format coverage is narrower than FFmpeg's. The app must be honest: "this file
  uses a format we don't compress yet" beats a corrupted or stalled job.
- Hardware encoder behaviour varies by SoC. Verification (ADR 0005) is not
  optional; some encoders produce files that fail to decode on other devices.
- Adding FFmpeg later is a licence event: the maintained GPL variants (x264,
  x265) would force the whole app to GPL, which conflicts with ADR 0007.

## Alternatives considered

- **FFmpeg via a maintained fork** — one engine for everything, but software
  encoding is slow and hot, the forks carry supply-chain risk, and the LGPL
  bookkeeping (notices, relinking, source offer) is real work.
- **`ffmpeg` with MediaCodec enabled** — the maintained fork gates hardware
  acceleration behind a paid tier; depending on a commercial tier for a core
  feature is not acceptable for an MIT project.
- **libavif/libwebp via NDK for images** — better AVIF support, but needs a
  native build on a host whose NDK cannot run. Deferred until it buys something
  measurable.
