# Open questions

Decisions we have not heard back on. Each has a **default already assumed in
the code**, so work is not blocked; change the default and the ADR that depends
on it when the answer arrives.

| # | Question | Default assumed | Affects |
| --- | --- | --- | --- |
| 1 | Package id `page.farba.smalllight`? | yes | ADR 0009 |
| 2 | Minimum Android version | API 26 (Android 8) | ADR 0009 |
| 3 | Branding: logo, accent colour, icon style | minimal warm-amber "small light" mark on near-black, generated adaptive icon | UI, store listing |
| 4 | Languages | English only for v1, strings extracted for translation | UI |
| 5 | Audio files: compress or leave alone? | leave alone; listed as "not compressed" | engine scope |
| 6 | Advanced features in v1 vs v1.1 | exceptions, folder-only, single file, share intake in v1; scheduling and history in v1.1 | roadmap |
| 7 | Scheduled runs | off by default, opt-in "while charging" | service |
| 8 | Temporary backup window | off; undo is a report, not a restore | ADR 0005 |
| 9 | Git remote | local repo; owner pushes to Codeberg | workflow |
| 10 | Release signing | debug key during development; release keystore generated on request, never committed | release |
| 11 | `how it works` copy | three plain-language steps, no codec names | UI |
| 12 | Super-mode confirmation | explicit checkbox + red button, once per run | UI |

## Answered

| Question | Answer | Recorded in |
| --- | --- | --- |
| What to compress in v1 | images, video, PDF | ADR 0002, 0006 |
| Engine | Media3/MediaCodec + platform image encoders + PDFBox | ADR 0002 |
| Distribution | Codeberg/F-Droid, All-files access | ADR 0004 |
| Safety model | verified in-place replace, no backup | ADR 0005 |
| Licence | MIT | ADR 0007 |
| Rust | not in v1 | ADR 0001 |
| Device testing | wireless adb to the owner's phone | docs/testing.md |
