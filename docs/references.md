# References

Upstream projects we have looked at when making a decision. Clones live under
the gitignored `reference/` directory (never committed); each entry names the
ADR where the takeaway is recorded and what, if anything, we borrowed.

| Project | URL | Used for | Borrowed / rejected | ADR |
| --- | --- | --- | --- | --- |
| quick-search | https://github.com/teja2495/quick-search | Indexing MediaStore on-device | Borrowed the shape of `FileNameIndex`: compact parallel-array index, `ContentObserver` invalidation, cheap rebuild. Did not borrow search/fuzzy ranking or names, and did not copy code. | 0010 |
| Small Light (farba) | https://farba.codeberg.page | Product concept and wording | Product premise only (one big CTA, in-place saving, Space saver vs Super space saver). No code or assets. | — |
| Lucchetto/SuperImage | https://github.com/Lucchetto/SuperImage | Big Light: on-device upscaling | Examined Real-ESRGAN via MNN (C++/JNI) and a multi-tens-of-MB model in a separate submodule. Rejected as the v0.5 engine: native toolchain, large model, and upscaling is a different promise from restoring a degraded photo. Nothing copied. | 0013 |
| sensifai/Mobile_Image-Video_Enhancement | https://github.com/sensifai/Mobile_Image-Video_Enhancement | Big Light: enhancement model | Adopted the MIT-licensed FEQE enhancement TFLite model (196 KiB, same-size, dynamic input). Re-read its MIT LICENSE and copied only the model file + licence notice into `app/src/main/assets/models/`. Its TensorFlow-Lite Support preprocessing was not copied; our own tiling and buffers use the documented normalisation constants. Its 4× SR model is left for later. | 0013 |
| TomRoush/PdfBox-Android | https://github.com/TomRoush/PdfBox-Android | PDF compression | Adopted `com.tom-roush:pdfbox-android:2.0.27.0` (Apache-2.0) through its public API: page/form image XObject walk, Bitmap decode, JPEGFactory re-encode, full rewrite, MemoryUsageSetting. No code copied. | 0012 |
| Google LiteRT | https://ai.google.dev/edge/litert | On-device inference runtime | Adopted `com.google.ai.edge.litert:litert:2.5.0` (Apache-2.0) for the `org.tensorflow.lite.Interpreter` API. | 0013 |
| AndroidX Media3 | https://github.com/androidx/media | Video transcoding and MP4 muxing | Adopted `androidx.media3:media3-{transformer,effect,muxer,container,exoplayer,common}:1.11.1` (Apache-2.0). Read upstream sources to confirm Transformer lifecycle/cancellation, muxer metadata filtering (`Mp4OrientationData`, `Mp4TimestampData`, XMP `uuid`), audio pass-through rules and encoder fallback behaviour. No code copied; FFmpeg is not bundled. | 0002, 0017 |
| eugeneware/ffmpeg-static | https://github.com/eugeneware/ffmpeg-static | Generating synthetic test fixtures | Used a development-only FFmpeg 6.0 static binary to produce the four small `clip-*` fixtures (`testsrc2` + `sine`); the binary is not shipped, added as a dependency or committed. | 0017 |

When a new reference is examined, add a row here and record any decision it
changed as an ADR. References are inspiration and evidence, never a
dependency: only code we consciously adopt lands in `app/` under the licence
in ADR 0007.
