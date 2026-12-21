# 0013 — Big Light: on-device quality enhancement

Status: accepted
Date: 2026-12-21

## Context

Compression is irreversible. A file that was pushed too far — an old photo
re-saved at 60 %, a screenshot of a screenshot — cannot be repaired by
compressing it differently. The user asked for a second, clearly separate tool
for exactly those files: **Big Light**, reachable from Advanced, where the user
picks the files that need help and gets a better copy back.

Two reference projects were examined (see `docs/references.md`):

- **Lucchetto/SuperImage** — Real-ESRGAN 4× upscaling through MNN (C++/JNI) and
  a desktop build. Models live in a separate repository; the model used is
  tens of megabytes. Good for upscaling, heavy for a small utility, and a C++
  toolchain plus per-ABI binaries would dominate the APK.
- **sensifai/Mobile_Image-Video_Enhancement** — an MIT-licensed Android SDK with
  FEQE models: a 196 KiB enhancement model and a 400 KiB super-resolution model,
  both TFLite, both run fully on device. The enhancement model is same-size and
  supports dynamic input, which makes tiling practical.

The second one matches the product: small, offline, Apache-2.0/MIT-compatible,
and aimed at exactly the "restore a degraded image" case. The first is a better
upscaler but not a better fit for an app whose main job is saving space.

## Decision

### 1. Engine: LiteRT + the FEQE enhancement model

Big Light uses Google's LiteRT runtime
(`com.google.ai.edge.litert:litert:2.5.0`, Apache-2.0, `org.tensorflow.lite.*`
API) with `Sensifai_Enhancement_TFLite.tflite` from the MIT-licensed Sensifai
repository. The model is:

- **same-size**: it reconstructs detail and colour in an image without changing
  its dimensions, so the result can replace a degraded photo visually without
  inventing a new resolution;
- **dynamic-input**: input must be a multiple of 4 in each dimension, which is
  what makes tiled inference possible;
- **small**: 196 KiB, so it is bundled in `app/src/main/assets/models/` with its
  licence notice. Bundling keeps the first run offline and the APK impact
  negligible (ADR 0014 covers the download policy for larger models).

The 4× super-resolution model is **not** shipped in this milestone. It is a
different promise (upscaling, not restoration), it multiplies memory and output
size, and it needs its own quality comparison. It stays on the roadmap as an
optional second mode.

### 2. Tiled inference with overlap

A 12 MP photo cannot be fed to the model in one piece. `EnhanceSpec` describes a
pure tiling plan:

- tiles of 512 × 512, each extended by 32 px of context on every side that has
  neighbours (576 × 576 inputs, still a multiple of 4);
- after inference, only the inner 512 × 512 (or the edge remainder) is copied
  into the output, so seams fall outside the kept region;
- the input's longest side is capped at 4096 px before enhancement. Larger
  photos are downscaled first; the UI says so rather than silently spending
  minutes and memory.

Inference runs on CPU with four threads, one file at a time. The run is a
foreground `dataSync` service with a progress notification and a Cancel action,
and it honours the same thermal pause as compression. A file that has started
always finishes writing; cancel stops the next file.

### 3. Output is a new file, never a replacement

Big Light is the opposite of the main flow: it must not destroy the file the
user is trying to rescue. The processor:

1. decodes the picked source (SAF URI) with EXIF orientation baked in;
2. enhances it tile by tile;
3. encodes a JPEG at quality 95 (the point is quality, so the output is usually
   **larger** than the degraded input);
4. copies the source's EXIF tags, sets orientation to NORMAL;
5. writes `Pictures/Small Light/<name>-big-light.jpg` (with `-2`, `-3`, … on
   collision), fsyncs, and asks MediaStore to index it.

The original file is only read. There is no journal entry, no atomic replace and
no risk to the source; a failed run leaves nothing but a temp file in the app's
cache, which is deleted.

### 4. Only user-selected files

Big Light never scans the library. Advanced opens a system picker
(`OpenMultipleDocuments`, `image/*`), and only those URIs are processed. This is
the user's explicit request and it also keeps the feature honest: enhancement is
slow and subjective, so the user decides which files are worth it.

v0.5 enhances photos. Video frames and PDF images are explicitly out of scope
for this milestone; the screen says "photos" instead of implying more.

### 5. Model files and the APK

Bundled: the 196 KiB enhancement model and its MIT notice. No network
permission is added in this milestone. If a future, larger model (for example a
4× super-resolution model) is adopted, ADR 0014's download rules apply: HTTPS,
pinned SHA-256, user-visible download, offline fallback message, and the
INTERNET permission only then.

## Consequences

- The APK grows by the LiteRT runtime (about 8.5 MB unpacked across ABIs, roughly
  2–3 MB per installed ABI) plus 196 KiB of model. Release builds are
  ABI-split by the store; F-Droid builds per architecture.
- Enhancement is a plausible reconstruction, not a recovery. The UI says so:
  Big Light "rebuilds detail that looks right"; it cannot bring back what the
  compressor threw away.
- Expect several seconds per megapixel on a mid-range phone, and heat. The
  service is single-file, cancellable and thermally guarded.
- Output files are larger than their sources. The results screen shows both
  sizes so the trade is visible.
- The FEQE model's licence is MIT as distributed in the Sensifai repository;
  the model file and notice are copied verbatim. If that ever changes upstream,
  the bundled copy and this record are the pinned evidence.
- The model is executed by LiteRT's `org.tensorflow.lite.Interpreter`
  compatibility API. If a future LiteRT removes it, only `EnhanceEngine` changes.
