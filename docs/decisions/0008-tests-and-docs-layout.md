# 0008 — Tests live in `tests/`, decisions in `docs/`

Status: accepted
Date: 2026-12-20

## Context

The project owner asked for `tests/` and `docs/` to be maintained strictly, and
for every decision to be documented. Android convention puts tests in
`app/src/test` and `app/src/androidTest`; leaving them there would make the
required `tests/` directory a dumping ground or a lie.

## Decision

- `tests/unit/` — JVM tests (JUnit 5 + kotlin.test), wired into the `test`
  source set by Gradle.
- `tests/androidTest/` — instrumented tests (AndroidJUnit4), wired into
  `androidTest`.
- `tests/fixtures/` — small real files (a 40 KB JPEG, a 3 s 240p MP4, a 2-page
  scanned PDF, a corrupted MP4, a signed PDF). Never generated at test time
  from random data; the point is realism.
- Gradle points the source sets at these directories so `./gradlew test` and
  `connectedAndroidTest` work normally.
- `docs/decisions/` is append-only (see `docs/README.md`).
- Commits follow Conventional Commits (`feat:`, `fix:`, `docs:`, `test:`,
  `refactor:`, `chore:`), one logical change each. Every ADR is committed with
  the change it describes, or before it.

## Consequences

- Test paths in IDE and CI are non-standard; `./gradlew test` still works, and
  `docs/testing.md` explains the layout.
- Fixtures are committed binaries, a few hundred KB total. They are the only
  binary files in the repository.
- `core/` is expected to stay above 80 % line coverage; `engine/` is covered by
  instrumented tests on a real device, where codecs exist.

## Alternatives considered

- **Standard Android layout, `tests/` as a symlink** — symlinks confuse Git on
  some platforms and Windows checkouts.
- **`tests/` holding only documentation** — satisfies the letter, not the
  intent.
