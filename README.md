# Small Light

An Android app that frees storage with one tap: it re-encodes photos, videos and
PDF images to smaller versions that look the same, verifies every result, then
swaps it in place of the original.

Made by [farba](https://farba.codeberg.page).

> **Status:** v0.3 photo compression, built and unit-tested; **awaiting a
> device run**. With All-files access the app scans images, videos and PDFs,
> estimates what could shrink, and in the confirm dialog compresses **photos**
> in place: each output is fully decoded, size-checked (≥10 % smaller),
> metadata-preserved, fsynced and atomically moved over the original, then
> MediaStore is updated. A foreground notification shows progress with
> pause/resume/cancel; thermal and low-battery guards pause the run. Videos
> and PDFs are still only estimated and the UI says so — they are untouched
> until the next milestones. Super space saver requires explicit confirmation
> that quality may visibly drop.

### What a run does

- **Images only, one at a time.** Sources become WebP (`.jpg`/`.png` → `.webp`);
  PNG uses lossless WebP on Android 11+, lower versions skip it.
- **Verified replace, no backup.** The original is replaced only after the
  output decodes and is at least 10 % smaller; originals are not restorable.
- **Resumable and safe on crash.** A Room journal and embedded XMP marker stop
  repeat compression; the next start sweeps interrupted temp/target state.
- **Pause/cancel between files.** Active files always finish atomically.
- **Nothing leaves the phone.** No network permission; debug key until a
  release key is requested.

## What it does

- **One big button.** Scan the device, show what can be reclaimed, compress.
- **Two modes.** *Space saver* targets visually lossless output. *Super space
  saver* trades visible quality for more space and warns first.
- **Advanced.** Exceptions, folder-only runs, single files, per-type codec and
  quality settings, scheduling, share-sheet intake, reset to defaults.
- **Nothing leaves the device.** No network permission in the release build.

## Documentation

Everything we decide is written down, because the risky part of this product is
not the UI — it is touching other people's files.

- [docs/README.md](docs/README.md) — index, and how decisions are recorded
- [docs/decisions/](docs/decisions/) — architecture decision records (ADRs)
- [docs/architecture.md](docs/architecture.md) — how the pieces fit
- [docs/testing.md](docs/testing.md) — test strategy and what `tests/` holds
- [docs/roadmap.md](docs/roadmap.md) — what ships in which version

## Building

```sh
./gradlew :app:assembleDebug
```

Requires JDK 17+ and an Android SDK with platform 37. The Gradle wrapper is
committed, so no local Gradle install is needed.

## License

MIT — see [LICENSE](LICENSE).
