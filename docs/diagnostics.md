# Diagnostics reports

Small Light can write a local research log as a Markdown and JSON pair. The
feature is off by default and is intended for testing and field reports. Nothing
is uploaded; the app has no `INTERNET` permission (ADR 0014, 0016).

## Turning it on

1. Open **Advanced**.
2. Scroll to **Developer** and enable **Developer mode**.
3. Optionally enable **Auto-save report after each run**.
4. Use **Generate diagnostics report** or **Run self-checks**.

Reports are written to:

```
Documents/Small Light/reports/smalllight-report-YYYYMMDD-HHMMSS.md
Documents/Small Light/reports/smalllight-report-YYYYMMDD-HHMMSS.json
```

The same path is visible from a file manager on the phone, so no ADB is needed.
Both files are written atomically: a report is either complete or absent.

## What is recorded

The JSON is canonical. The Markdown is rendered from the same model, so the two
exports cannot disagree.

| Section | Contents |
| --- | --- |
| App | Package name, version name, version code |
| Device | Manufacturer, model, SDK, Android release, supported ABIs |
| Access | Storage state, All-files, legacy read/write, notification permission |
| Plan | Last preview: mode, counts, bytes, estimated savings, every item and decision |
| Runs | Compression and Big Light runs since process start |
| Self-checks | Last explicit self-check results |
| Exceptions | Sanitised exceptions not tied to a run |

A run records:

- `kind` (`compression` or `big_light`), id, start/finish, mode;
- duplicate flags (`removeDuplicates`, `writeDuplicateMap`); video codec is
  logged in the `run_started` event message and per-video `video_started`
  events carry codec and `deepVerify`;
- video verification labels `video_end_to_end_scan` or
  `video_end_to_end_scan+deep_5_frames`;
- cancellation and top-level error;
- totals: total, processed, compressed, skipped, failed, bytes saved,
  duplicates removed, duplicate bytes freed, warnings, enhanced, output bytes;
- ordered events (run start, pauses/resumes, duplicate scan, map writes, video
  start, finish);
- per-file outcomes with source/output/estimated bytes, error code/message,
  warning, verification and MediaStore warning;
- duplicate groups (hash, size, kept path, removed paths) and the map path;
- Big Light outputs (source name, output path, source/output bytes);
- run-specific exceptions.

## Schema version 1

Top-level object:

```json
{
  "schemaVersion": 1,
  "reportId": "20261221-143005",
  "generatedAt": "2026-12-21T14:30:05+05:30",
  "app": {
    "packageName": "page.farba.smalllight",
    "versionName": "0.6.0",
    "versionCode": 7
  },
  "device": {
    "manufacturer": "Google",
    "model": "Pixel 8",
    "sdkInt": 35,
    "release": "15",
    "abis": ["arm64-v8a"]
  },
  "access": {
    "storageState": "AllFiles",
    "allFiles": true,
    "legacyRead": true,
    "legacyWrite": true,
    "notificationsGranted": true
  },
  "plan": null,
  "runs": [],
  "selfChecks": [],
  "exceptions": []
}
```

`plan` is either `null` or an object with:

```json
{
  "mode": "SpaceSaver",
  "scannedCount": 3,
  "scannedBytes": 6598656,
  "eligibleCount": 2,
  "eligibleSourceBytes": 6291456,
  "estimatedBytesAfter": 2369390,
  "estimatedSavingsBytes": 3922066,
  "skippedCount": 1,
  "pendingCount": 0,
  "items": [
    {
      "id": 1,
      "path": "/storage/emulated/0/DCIM/photo.jpg",
      "displayName": "photo.jpg",
      "kind": "Image",
      "sizeBytes": 4194304,
      "decision": "compress",
      "estimatedBytesAfter": 586811,
      "skipReason": null
    }
  ]
}
```

`decision` is `compress`, `skip` or `pending`. `skipReason` is a `SkipReason`
name (`TooSmall`, `AlreadyEfficient`, `UnsupportedFormat`, `UnknownDimensions`,
`UnknownDuration`, `Excluded`) when the decision is `skip`.

A run object has the shape below; nullable fields are present and set to `null`
rather than omitted, so consumers can rely on the key set:

```json
{
  "id": "compression-20261221-143010-0",
  "kind": "compression",
  "startedAt": "2026-12-21T14:30:10+05:30",
  "finishedAt": "2026-12-21T14:32:00+05:30",
  "mode": "SpaceSaver",
  "flags": {
    "removeDuplicates": true,
    "writeDuplicateMap": true
  },
  "cancelled": false,
  "errorMessage": null,
  "totals": {
    "total": 4,
    "processed": 4,
    "compressed": 2,
    "skipped": 1,
    "failed": 1,
    "bytesSaved": 4204645,
    "duplicatesRemoved": 1,
    "duplicateBytesFreed": 524288,
    "warnings": 1,
    "enhanced": 0,
    "outputBytes": 2086811
  },
  "events": [
    {
      "at": "2026-12-21T14:30:10+05:30",
      "kind": "run_started",
      "message": "mode=SpaceSaver videoCodec=H264 removeDuplicates=true writeDuplicateMap=true"
    }
  ],
  "files": [
    {
      "path": "/storage/emulated/0/DCIM/photo.jpg",
      "displayName": "photo.jpg",
      "kind": "Image",
      "outcome": "compressed",
      "sourceBytes": 4194304,
      "outputBytes": 586811,
      "estimatedBytesAfter": 586811,
      "errorCode": null,
      "errorMessage": null,
      "warning": null,
      "verification": "image_decoded_and_size_checked",
      "mediaStoreWarning": null
    }
  ],
  "duplicateGroups": [
    {
      "hash": "524288:0123456789abcdef",
      "sizeBytes": 524288,
      "keptPath": "/storage/emulated/0/DCIM/photo.jpg",
      "duplicatePaths": ["/storage/emulated/0/Pictures/photo copy.jpg"]
    }
  ],
  "duplicateMapPath": "/storage/emulated/0/Documents/Small Light/duplicate-map-20261221-143010.txt",
  "bigLightOutputs": [],
  "exceptions": []
}
```

File `outcome` values are `compressed`, `skipped`, `failed`,
`duplicate_removed`, `duplicate_skipped`, `duplicate_failed` and `enhanced`.
Duplicate work is counted in `processed` and `total`; duplicate removals are
reported separately from compression savings.

Self-check entries are `{ "name", "passed", "detail" }`. Exception entries are
`{ "context", "message", "sanitizedTrace" }`.

## Privacy

- No network, no telemetry, no automatic sharing.
- Reports contain user file paths and duplicate locations by design.
- Exception messages and stack traces replace absolute paths with `<path>` and
  keep at most 60 trace lines.
- The feature is off unless the user enables developer mode.

## Fixtures and tests

Committed under `tests/fixtures/diagnostics/`:

| File | Purpose |
| --- | --- |
| `plan-space-saver.json` | Planner input plus expected totals; replayed through `Planner` in `DiagnosticsReportTest` |
| `sample-report.json` | Complete schema-1 report; parsed by the test-only `MiniJson` reader and checked for coherent totals |

`DiagnosticsReportTest` also checks the encoder's top-level key set, the
Markdown rendering and the path sanitiser. When the schema changes, update the
model, encoder, Markdown renderer, this document and both fixtures together.

## Limits

- The recorder is process-local. A process death loses the in-memory run log;
  the journal still protects files.
- Auto-save is off by default and only writes after a run, not continuously.
- The plan snapshot contains one item per planned file. On very large libraries
  this can make a report large; that is preferable to a report that hides what
  was planned.
- A report is a record, not a backup. It cannot restore compressed or removed
  files.
