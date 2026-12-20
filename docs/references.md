# References

Upstream projects we have looked at when making a decision. Clones live under
the gitignored `reference/` directory (never committed); each entry names the
ADR where the takeaway is recorded and what, if anything, we borrowed.

| Project | URL | Used for | Borrowed / rejected | ADR |
| --- | --- | --- | --- | --- |
| quick-search | https://github.com/teja2495/quick-search | Indexing MediaStore on-device | Borrowed the shape of `FileNameIndex`: compact parallel-array index, `ContentObserver` invalidation, cheap rebuild. Did not borrow search/fuzzy ranking or names, and did not copy code. | 0010 |
| Small Light (farba) | https://farba.codeberg.page | Product concept and wording | Product premise only (one big CTA, in-place saving, Space saver vs Super space saver). No code or assets. | — |

When a new reference is examined, add a row here and record any decision it
changed as an ADR. References are inspiration and evidence, never a
dependency: only code we consciously adopt lands in `app/` under the licence
in ADR 0007.
