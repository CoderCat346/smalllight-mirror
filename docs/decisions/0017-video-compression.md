# 0017 — Video compression with Media3 Transformer

Status: accepted
Date: 2026-12-23

## Context

ADR 0002 chose Media3 `Transformer` 1.11.1 over `MediaCodec` for video, and
ADR 0005 fixed the safety contract for replacing originals. Until v0.6 the run
only encoded images and PDFs: videos were scanned, estimated and listed, then
left untouched because no verified video pipeline existed.

Video adds three problems the image/PDF paths do not have:

- a video container can carry codecs an MP4 muxer cannot write, and long
  hardware encodes heat the phone;
- container changes (`.mov` → `.mp4`) change the filename, which the preview
  must disclose before the run;
- verification needs to read every sample of a long file, not just decode one
  image.

## Decision

### 1. One pipeline, MP4 output

`VideoEngine` wraps `Transformer` over hardware `MediaCodec`. Output is always
MP4 (`video/mp4`), encoded to
`<dir>/.<original-name>.smalllight.tmp` with `InAppMp4Muxer`. The original is
never touched until fsync, verification and atomic replacement succeed.

- Default video codec is **H.264** (`video/avc`), which plays everywhere.
- **HEVC** (`video/hevc`) is selectable in Advanced, persisted in
  `CompressionSettings` (`SharedPreferences`, default H.264), and included in
  `Policy.policyId` so switching codec changes what counts as handled.
- If the phone has no decoder for the source codec or no encoder for the
  requested output codec, the file is **skipped** as `unsupported_format`, not
  forced through software. `DefaultEncoderFactory` format fallback is disabled
  so a request for HEVC cannot silently become H.264; the verifier checks the
  actual output MIME anyway.

### 2. Caps and quality knobs

`VideoTargets.plan` derives the output from the source's **display**
dimensions and frame rate:

- long side capped by the mode (`1920` space saver, `1280` super saver), never
  upscaled, both dimensions rounded down to even;
- frame rate capped at the policy's assumed 30 fps via
  `EditedMediaItem.Builder.setFrameRate`;
- bitrate = width × height × capped fps × `videoBitsPerPixel`, with HEVC
  multiplied by `Policy.HEVC_EFFICIENCY_FACTOR` (0.72, matching the documented
  25–35 % advantage), clamped to 150 kbps–80 Mbps;
- `Presentation.createForWidthAndHeight(..., LAYOUT_SCALE_TO_FIT_WITH_CROP)`
  makes the encoder produce exactly the planned display size.

Rotation is carried into the output: `InAppMp4Muxer` adds
`Mp4OrientationData(format.rotationDegrees)` for the video track, and
verification compares displayed width/height (encoded dimensions swapped on
quarter turns).

### 3. Audio is copied whenever MP4 can carry it

`VideoTargets.audioAction`:

- no audio stream → no audio track;
- source audio MIME in `MP4_AUDIO_MIMES` (`audio/mp4a-latm`, `audio/3gpp`,
  `audio/amr-wb`, `audio/opus`, `audio/vorbis`, `audio/raw`, `audio/iamf`) →
  **copy** the audio samples; no audio MIME is requested so Transformer passes
  them through when the muxer supports them;
- anything else → transcode to AAC-LC at 128 kbps (`audio/mp4a-latm`), and
  skip the file as `unsupported_format` if the phone has no AAC encoder.

The verifier checks that the output has exactly the expected audio MIME (or no
audio track when the source had none).

### 4. Filenames and containers

`VideoTargets.changesContainer` is decided by the extension:

- `.mp4` and `.m4v` keep their path and MediaStore row (updated in place with
  size, modified time, MIME `video/mp4`, width, height and duration);
- every other extension (`.mov`, `.webm`, `.mkv`, `.3gp`, …) is written to a
  collision-safe `.mp4` target (`name-1.mp4`, `name-2.mp4`, … if occupied).
  The old file is removed only after the new one is in place; if unlinking the
  old name fails, the compressed copy is kept and the result carries a warning.
  MediaStore inserts a new `.mp4` row preserving `DATE_TAKEN`, `DATE_ADDED`,
  bucket and relative path, then deletes the old row, falling back to the media
  scanner with a warning if the provider refuses.

`HomeScreen`'s confirmation dialog lists eligible videos whose extension will
change (`old name → new name`) before the run starts, satisfying ADR 0005.

### 5. Verification and deep sampling

`VideoFileProcessor` mirrors the image/PDF order: encode → fsync → verify →
preserve the file `mtime` → atomic move → hook/reconcile → journal. Failure
deletes the temp and leaves the source byte-identical.

`VideoVerifier` checks:

1. output bytes ≥ `minSavingsRatio` smaller (10 % default);
2. probe sees a video track with the expected MIME and **displayed**
   dimensions;
3. duration is within 1 % of the source;
4. audio track is exactly as expected (see section 3);
5. the embedded `smalllight/v1;<sourceBytes>;<policyId>` marker survives in a
   top-level MP4 XMP `uuid` box;
6. `mvhd` creation and modification timestamps are present and within 2 s of
   the source's (source `mvhd`, or source file mtime when the source has none);
7. **every sample of every track** reads end-to-end through `MediaExtractor`,
   with an early track-end check to catch truncation, and at least one video
   sample exists;
8. the first and last frames decode through `MediaMetadataRetriever`
   (`OPTION_CLOSEST`); a sampled subset also decodes frames spread across the
   file.

Deep verification decodes `VideoVerifyPolicy.DEEP_FRAME_COUNT = 5` frames at
fractions 0, 0.25, 0.5, 0.75 and 1.0. Every fifth video in a run (0-based
ordinal 0, 5, 10, …) is deep-verified, and **every HEVC output** is always
deep-verified. `VideoFileProcessor` rejects HEVC outright if the caller did
not request deep verification.

Because Media3's `Transformer` writes its own timestamps and does not carry our
XMP marker, the muxer's `MetadataProvider` removes conflicting
`Mp4TimestampData`/`XmpData` entries and inserts the source-derived timestamps
and our marker before the MP4 is closed.

### 6. Long encodes pause safely

The run's existing thermal (SEVERE+), low-battery (below 15 % while not
charging) and user-pause guards now apply inside a video encode as well as
between files. A watchdog polls `shouldAbort` every 750 ms on the main thread;
when the guard trips or Cancel is pressed it calls `Transformer.cancel()` and
returns `Paused`/cancellation. `VideoFileProcessor` deletes the temp, and the
service waits for the guard to clear, then retries the **same** file without
counting it processed or failed and without writing a failure journal row. A
cancel during the pause stops the run cleanly; temporary `IS_PENDING` rows are
cleared whenever the encode does not complete.

Videos stay last in planner order (after images and PDFs) because they generate
the most sustained heat. The opt-in duplicate pass still runs before
compression (ADR 0015); removed paths are filtered out before work is counted,
and duplicate work keeps its own counters (`c.total = c.processed + work.size`).

### 7. Diagnostics

Runs record `videoCodec` in the `run_started` event and a `video_started` event
per file with codec and `deepVerify` flag. Completed video outcomes report
verification `video_end_to_end_scan` or
`video_end_to_end_scan+deep_5_frames`, plus any warning from removing the old
name or reconciling MediaStore. Pause/resume events come from the same guard
path as other files.

## Consequences

- Videos join the same verified in-place run, journal, crash sweep and
  MediaStore reconciliation as photos and PDFs, with no new permission and no
  network.
- The APK grows by Media3 Transformer/effect/muxer/container/ExoPlayer/common
  (Apache-2.0). No native FFmpeg library is bundled.
- Files the phone cannot decode or encode are skipped honestly; AV1/VP9
  containers that decode and whose audio MP4 cannot carry may be skipped if the
  phone lacks an AAC encoder. No software fallback exists in v0.6.
- Verification re-reads the entire output; on long videos this costs real time
  and battery, and deep sample frames add five bitmap decodes for sampled/HEVC
  files.
- A container-changing compression renames the file. Apps holding the old path
  may briefly see it missing; MediaStore keeps dates and bucket via a new row.
- The video VMAF quality floor (≥93 space / ≥80 super) is still a planned
  sampled test: verification proves validity, dimensions, duration and size,
  not perceptual quality. Device runs are still required before claiming real
  encoder behaviour.

## Alternatives considered

- **Always keep the source container** — a Matroska/WebM muxer is not in the
  in-app Media3 muxer set, and keeping `.mov` while writing MP4 bytes or a
  changed container would confuse players. Renaming only on container change
  with explicit preview disclosure is honest.
- **Transcode every audio track to AAC** — simpler expectations, but needless
  lossy generation and extra heat when Opus/AAC/AMR audio can be copied.
- **Always use HEVC by default** — smaller files, but older devices and some
  players cannot decode HEVC; H.264 remains the safe default and HEVC is an
  explicit Advanced choice.
- **Trust `ExportResult` without a full scan** — misses truncated files and
  vendor encoders that produce unplayable tails; ADR 0005 requires the scan.
- **Verify only the first/last frame** — cheap, but not enough for HEVC vendor
  variance; deep sampling runs for a deterministic subset and all HEVC.
- **Add FFmpeg for exotic containers now** — ADR 0002's licensing, size and
  heat arguments still hold; skip and report instead.
- **Pause only between files** — a long 4K clip could run for minutes after a
  thermal warning; the watchdog cancels in-flight work to protect the phone.
