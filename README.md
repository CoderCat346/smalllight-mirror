# Small Light

An Android app that frees storage with one tap: it re-encodes photos, videos and
PDF images to smaller versions that look the same, verifies every result, then
swaps it in place of the original.

Made by [farba](https://farba.codeberg.page).

> **Status:** v0.5.1 — photo and PDF compression, Big Light, opt-in exact
> duplicate cleanup and local developer diagnostics, built and unit-tested;
> **awaiting a device run**. With All-files access the app scans
> images, videos and PDFs, estimates what could shrink, and in the confirm
> dialog compresses **photos and PDFs** in place: each output is verified
> (photos fully decoded and dimension-checked, PDFs rendered with Android's
> PdfRenderer, both ≥10 % smaller), metadata-preserved, fsynced and atomically
> moved over the original, then MediaStore is updated. A foreground
> notification shows progress with pause/resume/cancel; thermal and
> low-battery guards pause the run. Videos are still only estimated and the UI
> says so — they are untouched until the video milestone. Super space saver
> requires explicit confirmation that quality may visibly drop.
>
> **Big Light** (Advanced → Big Light) is the opposite tool: pick photos that
> were compressed too hard and an on-device FEQE model (196 KiB, bundled, MIT)
> enhances a copy in `Pictures/Small Light/`. Originals are never changed and
> nothing is uploaded. See ADR 0013.
>
> **Duplicate copies** are an off-by-default checkbox in the confirm dialog:
> exact byte-for-byte copies can be removed before compression, with an
> optional `.txt` map of kept/removed paths in `Documents/Small Light/`
> (ADR 0015). **Advanced → Developer** (also off by default) writes local
> `.md` + `.json` research reports to `Documents/Small Light/reports/` and runs
> self-checks; nothing is uploaded (ADR 0016, `docs/diagnostics.md`).

### What a run does

- **Photos and PDFs, one at a time.** Images become WebP (`.jpg`/`.png` →
  `.webp`; PNG uses lossless WebP on Android 11+, lower versions skip it);
  PDFs keep their name and only their embedded JPEG/Flate images are
  downsampled and re-encoded (ADR 0012).
- **Verified replace, no backup.** The original is replaced only after the
  output verifies and is at least 10 % smaller; originals are not restorable.
- **Resumable and safe on crash.** A Room journal and embedded XMP marker stop
  repeat compression; the next start sweeps interrupted temp/target state.
- **Pause/cancel between files.** Active files always finish atomically.
- **Opt-in duplicate cleanup.** Exact SHA-256 matches only, chosen before
  compression; the surviving copy is deterministic and a map can record where
  removed copies used to be.
- **Nothing leaves the phone.** No INTERNET permission; compression codecs
  and the 196 KiB Big Light model are bundled. Runtime code downloads are
  rejected; larger models would follow ADR 0014. Debug key until a release key
  is requested.

## What it does

- **One big button.** Scan the device, show what can be reclaimed, compress.
- **Two modes.** *Space saver* targets visually lossless output. *Super space
  saver* trades visible quality for more space and warns first.
- **Big Light.** Pick degraded photos; rebuilds detail on-device and saves an
  enhanced copy without touching the original (photos only in v0.5).
- **Advanced.** Big Light and developer diagnostics work today; exceptions,
  folder-only runs, single files, per-type codec and quality settings,
  scheduling, share-sheet intake and reset to defaults are still interface
  previews.
- **Nothing leaves the device.** No network permission in the release build.

## Documentation

Everything we decide is written down, because the risky part of this product is
not the UI — it is touching other people's files.

- [docs/README.md](docs/README.md) — index, and how decisions are recorded
- [docs/decisions/](docs/decisions/) — architecture decision records (ADRs)
- [docs/architecture.md](docs/architecture.md) — how the pieces fit
- [docs/testing.md](docs/testing.md) — test strategy and what `tests/` holds
- [docs/roadmap.md](docs/roadmap.md) — what ships in which version
- [docs/diagnostics.md](docs/diagnostics.md) — developer report schema and outputs

## Building

```sh
./gradlew :app:assembleDebug
```

Requires JDK 17+ and an Android SDK with platform 37. The Gradle wrapper is
committed, so no local Gradle install is needed.

## License

MIT — see [LICENSE](LICENSE).
