# 0012 — PDF compression with PDFBox-Android

Status: accepted
Date: 2026-12-21

## Context

PDFs are usually the largest documents on a phone after video, and their size is
almost always raster images: scans, photos pasted into a document, exported
slides. The text, vector art and fonts in a PDF are already compressed streams;
rewriting them gains little. What gains a lot is decoding each embedded image,
downsampling it to something a phone screen can actually show, re-encoding it as
JPEG, and writing the document back without the old image objects.

The product rules from ADR 0002/0005/0006 still apply: on-device only, no
upload, MIT-compatible dependencies, verified in-place replace with no backup
window, and the same 10 % floor that images use. ADR 0006 deferred the engine
until the image pipeline was proven; v0.4 is that point.

The user asked for current, stable methods, and for an explicit statement if a
different language or framework would be needed. Research (see
`docs/references.md`) found four realistic families:

| Option | Licence | Can re-encode images? | Android fit | Verdict |
| --- | --- | --- | --- | --- |
| **PDFBox-Android 2.0.27.0** (`com.tom-roush:pdfbox-android`) | Apache-2.0 | Yes: page/form resources expose `PDImageXObject`, decode to `Bitmap`, re-encode with `JPEGFactory` | Pure Java/Kotlin, minSdk 24, AAR 3.2 MB, works with our Compose app | **Chosen** |
| pdfium | BSD-3 | No public recompression API; native C++ and a large per-ABI binary | Needs JNI + a custom build | Rejected |
| MuPDF / Ghostscript | AGPL-3 | Yes | Native, and AGPL conflicts with our MIT distribution (ADR 0007) | Rejected |
| qpdf / pdfcpu | Apache-2.0 / Apache-2.0 | Structural clean-up only, no image recompression | Native / Go | Rejected as the main engine |

No new language or framework is required: PDFBox-Android is a JVM library and
the engine stays in Kotlin.

## Decision

### 1. Recompress raster images in page and form resources

`PdfEngine` walks each page's `PDResources`, and the resources of form XObjects
found there (up to three levels, with an identity set so a shared object is
visited once). For every `PDImageXObject` it considers:

- **Accepted:** `DCTDecode` (JPEG) and `FlateDecode` (PNG-style) images without a
  soft mask, without a stencil mask, and with a DeviceRGB/DeviceGray/Indexed
  colour space.
- **Skipped, deliberately:** `JPXDecode` (JPEG 2000, no reliable Android
  decoder), JBIG2/CCITT (bitonal scans; re-encoding them as JPEG makes them
  larger), CMYK/Separation/DeviceN colour spaces (Android's decoder can invert
  CMYK JPEGs), images with an `SMask` or `ImageMask` (alpha would be lost), and
  images whose encoded stream is under 64 KiB (not worth the risk or time).
- **Inline images** (`BI … ID … EI` inside content streams) are not touched in
  v0.4. They are rare in the files that matter and rewriting content streams
  safely is a separate project.

The target is the same policy knob images use: `imageQuality` (80 / 60) and
`maxImageDimension` (2560 / 1600). An image is only replaced when the new JPEG
is at most 90 % of the old encoded stream, so a document never grows because of
a recompression attempt.

### 2. Full rewrite, never incremental

PDFBox's incremental save appends objects and keeps the old image streams, so
the file would not shrink. The engine writes the whole document to a temp file
instead (`PDDocument.save(temp)`), which also drops objects that are no longer
reachable. The output is then verified before it is allowed near the original.

### 3. Verification uses Android's own renderer

After saving, `PdfVerifier`:

1. reopens the temp with `PdfRenderer` and compares the page count with the
   source;
2. renders the first, last and two middle pages into a small bitmap, so a broken
   image stream or a damaged content stream throws instead of shipping;
3. requires the temp to be at least `minSavingsRatio` (10 %) smaller than the
   source.

Only then does the processor fsync, preserve the source mtime, atomically rename
over the original, reconcile MediaStore's Files row, and journal the result.
Failures leave the original untouched and delete the temp. This is the ADR 0005
order with PDFBox and PdfRenderer in the encode/verify slots.

### 4. PDFs join the same run, after images

The run's work list becomes images first, then PDFs (the planner already ranks
them that way), with the same pause/cancel/thermal/battery guards, the same
journal and the same summary. Videos remained untouched until v0.6, when they
joined the same run (ADR 0017).

The preview's PDF estimate is deliberately conservative: it predicts a 15 %
reduction in Space saver and 30 % in Super space saver, and the run then reports
the measured result. Text-only PDFs will usually be skipped as `no_savings`;
that is honest, not a failure.

## Consequences

- The APK grows by roughly 3 MB (PDFBox-Android) plus BouncyCastle classes,
  which R8 strips in release builds. This is the price of not writing a PDF
  parser.
- Scanned PDFs can take tens of seconds each; the run is single-file and guarded
  by the same thermal rules as photos.
- Some PDFs will not shrink (text documents, already-downsampled scans) and are
  skipped. The UI reports them as skipped, never as saved bytes.
- A page that uses an image in a way PDFBox's resource walk cannot see (inline
  images, annotation appearance streams) keeps its original image.
- PDFBox is used through its public API only; no patched fork. If a future
  PDFBox-Android release changes the image API, the engine is isolated in
  `engine/PdfEngine.kt`.
- No INTERNET permission and no server: PDF bytes never leave the phone.
