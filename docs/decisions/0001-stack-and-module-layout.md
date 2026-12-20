# 0001 — Kotlin, Compose, and one Gradle module

Status: accepted
Date: 2026-12-20

## Context

Small Light is a single-purpose utility with a small team, built on an ARM
Android host with 7 GB of RAM. Build times and dependency surface matter more
than architectural purity. The UI is four screens; the hard part is the file
pipeline, not the module graph.

## Decision

- **Kotlin + Jetpack Compose**, Material 3, single-activity.
- **One Gradle module**, `:app`, with hard package boundaries:
  - `core/` — policy, planning, savings estimation, idempotency. Pure Kotlin,
    no Android file APIs, fully unit-testable on the JVM.
  - `engine/` — encoders (video, image, PDF) behind interfaces.
  - `data/` — journal (Room), settings (DataStore), MediaStore bridge.
  - `service/` — foreground service, notifications, scheduling.
  - `ui/` — Compose screens and view models.
- **AGP 9.5.3 with built-in Kotlin** (no `org.jetbrains.kotlin.android`
  plugin), Kotlin 2.5.0, Compose BOM 2026.12.00.
- **No Rust in v1.** The hot paths are hardware codecs and flash I/O; JNI on
  this host would need a hand-rolled clang + NDK-sysroot setup (the bundled NDK
  is x86_64-only) for no measured gain.

## Consequences

- Fast iteration and one build to keep green.
- Package boundaries are conventions, not compiler-enforced. Review discipline
  holds the line: `core/` must never import `android.*` file APIs, and a JVM
  test scans `core/` sources for such imports so drift fails the build.
- Revisit Rust if profiling shows the scanner/fingerprint stage above ~15 % of
  run time, or if we need streaming hashing without JVM allocation pressure.
- Revisit the single module if the build exceeds ~90 s warm or a second
  contributor joins.

## Alternatives considered

- **Multi-module (`:core`, `:engine`, `:ui`)** — better boundaries, slower
  builds on a 7 GB machine, and circular-dependency pain while the engine shape
  is still moving. Deferred, not rejected.
- **Kotlin Multiplatform** — no second target exists.
- **Flutter / React Native** — the pipeline needs deep Android APIs
  (MediaCodec, MediaStore, SAF); the bridge cost is not worth it.
