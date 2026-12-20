# Small Light

An Android app that frees storage with one tap: it re-encodes photos, videos and
PDF images to smaller versions that look the same, verifies every result, then
swaps it in place of the original.

Made by [farba](https://farba.codeberg.page).

> **Status:** v0.2 scan and plan, read-only. The app builds and installs; with
> All-files access it scans images, videos and PDFs, shows an estimated
> "reclaimable" number and the biggest predicted wins, and re-plans quietly
> when the library changes. **Nothing writes to your files yet** — the
> compression engine is the next milestone, and the UI says so.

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
