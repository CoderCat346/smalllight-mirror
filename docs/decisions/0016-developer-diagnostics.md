# 0016 — Developer mode and local diagnostics reports

Status: accepted
Date: 2026-12-21

## Context

Testing Small Light without a device is limited: JVM tests cover pure rules,
instrumented tests compile but cannot run yet, and ADB is not always available.
When a run behaves differently from the plan — a file skipped for an unexpected
reason, a MediaStore warning, a duplicate map that was not written — the useful
evidence is a structured record of what the app decided and what happened.

The user asked for developer mode that can produce research/testing logs as
`.md` and `.json`, readable from the phone's file manager, and for tests that
can replay an exported JSON. At the same time the app promises "nothing leaves
the phone" and has no INTERNET permission (ADR 0014). Diagnostics must be local,
explicit and sanitised.

## Decision

### 1. Developer mode is a persisted switch, off by default

Advanced gains a **Developer** section with:

- **Developer mode** — off by default; shows the tools below.
- **Auto-save report after each run** — off by default; only visible when
  developer mode is on.
- **Generate diagnostics report** — writes a `.md` and `.json` pair now.
- **Run self-checks** — runs the local checks and shows pass/fail.

The switches live in `SharedPreferences` (`DeveloperSettings`). The existing
Advanced controls are still local UI state; introducing DataStore for two
booleans would add a dependency and a migration for no benefit. If settings
export/import arrives (v0.7), the developer flags join that schema then.

### 2. Output under `Documents/Small Light/reports/`

Reports are written to:

```
Documents/Small Light/reports/smalllight-report-YYYYMMDD-HHMMSS.md
Documents/Small Light/reports/smalllight-report-YYYYMMDD-HHMMSS.json
```

The timestamp is local device time, second resolution. Files use the atomic
temp + fsync + rename helper (`LocalFiles.writeTextAtomic`), so a report is
either complete or absent. Shared Documents means no ADB, no root and no app
export flow are needed to retrieve one.

The JSON is the canonical export; the Markdown is rendered from the same
`ReportModel`, so the two can never disagree.

### 3. One canonical `ReportModel`, schema version 1

`core/ReportModel.kt` defines the data; `core/ReportJson.kt` encodes it with a
small deterministic writer; `core/ReportMarkdown.kt` renders the human view.
All three are pure Kotlin and covered by JVM tests. No `org.json` in `core/`
(Android's implementation is a JVM stub), no serialization dependency.

Top-level fields:

| Field | Contents |
| --- | --- |
| `schemaVersion` | `1`; bumped on any incompatible field change |
| `reportId` | Timestamp id, also in both file names |
| `generatedAt` | ISO-8601 with offset |
| `app` | Package, version name, version code |
| `device` | Manufacturer, model, SDK, release, supported ABIs |
| `access` | Storage state, All-files, legacy read/write, notifications |
| `plan` | Last preview snapshot, or `null` |
| `runs` | Compression and Big Light runs recorded in this process |
| `selfChecks` | Last self-check results |
| `exceptions` | Sanitised exceptions that were not tied to a run |

A run records its kind, start/finish time, mode, duplicate flags, cancellation,
error, totals, ordered events (start, pauses, duplicate scan, map writes,
finish), per-file outcomes, duplicate groups, map path, Big Light outputs and
its own exceptions. A file outcome records the path, display name, kind,
outcome, source/output/estimated bytes, error code/message, warnings,
verification and MediaStore warning.

The plan snapshot records the mode, scanned/eligible/skipped/pending counts,
totals, estimated savings, and one item per planned file with its decision and
skip reason. It is the same shape the planner produces; no second interpretation
exists.

### 4. Recording is process-local and bounded by the session

`DiagnosticsRecorder` is an in-memory singleton. Services and the view model
append facts as they happen; nothing is written until a report is generated or
auto-save runs. A process death loses the in-memory log — the journal still
covers file safety, and reports are for research, not recovery.

The recorder holds the last plan snapshot and all runs since process start.
Auto-save keeps the durable trail short without needing a retention policy.

### 5. Auto-save never changes the run

Auto-save runs after the run state has been finalised and the completion
notification has been prepared. A report write failure is recorded as an
exception and does not turn a successful compression run into a failed one.
Auto-save is off by default even when developer mode is on.

### 6. Paths are sanitised, everything stays local

`ReportSanitizer` replaces absolute filesystem paths (`/storage`, `/sdcard`,
`/data`, `/mnt`, `/home`, …) in exception messages and stack traces with
`<path>`, and truncates traces to 60 lines. Class names, line numbers, causes and
error codes remain useful for debugging.

Reports still contain user file paths for planned and processed files, duplicate
groups and Big Light outputs. That is the point of a research log, and it is why
the feature is opt-in, local, and never uploaded. There is no telemetry, no
crash reporter and no share automation.

### 7. Self-checks

The **Run self-checks** action verifies facts that are cheap and easy to get
wrong:

| Check | What it proves |
| --- | --- |
| `storage_access` | The app currently has the storage access its UI claims |
| `planner_savings_sanity` | A 4 MB photo plans as eligible with positive savings |
| `bundled_big_light_model` | The FEQE asset is present and exactly 199,952 bytes |
| `output_folder_writable` | A probe can be written and removed under the reports folder |
| `no_internet_permission` | The manifest still declares no `INTERNET` permission |

Self-checks do not modify user media. The output-folder probe is a temporary
file in `Documents/Small Light/reports/` and is deleted immediately.

### 8. Fixtures make the schema testable

`tests/fixtures/diagnostics/` holds:

- `plan-space-saver.json` — plan inputs plus expected totals; JVM tests replay
  it through `Planner`/`SavingsEstimator` and compare every total and item.
- `sample-report.json` — a complete schema-1 report; tests parse it with a tiny
  test-only JSON reader, check required fields, and verify that plan/run totals
  agree with the files and duplicate groups they describe.

The schema is documented in `docs/diagnostics.md`. A field rename or a new
required field must update the encoder, the Markdown renderer, the docs and the
fixtures in one change.

## Consequences

- A tester can hand back two files instead of a screen recording and a logcat
  excerpt, and the JSON can be replayed by a JVM test.
- The app gains no dependency and no permission. Reports work in airplane mode.
- Developer mode is discoverable only when enabled; normal users see no extra
  controls.
- The in-memory recorder costs some memory on large libraries (one report item
  per planned file). This is accepted for now; if it becomes measurable, the
  plan snapshot can be capped with an explicit `itemsTruncated` field.
- Report contents include user paths. They must never be attached to an
  automatic upload, and the UI copy says they are local.

## Alternatives considered

- **Logcat only.** Rejected: requires ADB, which is exactly what the user wants
  to avoid, and is unreadable on the phone.
- **A debug-only build variant.** Rejected: the user tests the same build they
  use, and developer mode is useful in release builds for field research.
- **`org.json` / Kotlin serialization / Moshi.** Rejected: a hand-written
  deterministic writer is ~200 lines, has no runtime dependency, keeps field
  order stable for diffs, and avoids the JVM stub problem in `core/`.
- **Uploading reports or using a crash service.** Rejected by ADR 0014 and the
  product promise.
- **Writing a report continuously during the run.** Rejected: extra I/O and
  failure modes in the hot path; auto-save after the run is enough, and the
  in-memory recorder survives a cancel.
- **DataStore for the two switches.** Rejected for now: SharedPreferences is
  already used by the app's small local state and needs no new dependency.
