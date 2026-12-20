# 0004 — All-files access, Codeberg/F-Droid distribution, no Play

Status: accepted
Date: 2026-12-20

## Context

The product's core promise is replacing originals *in place*, anywhere the user
keeps media. On Android 11+ that requires `MANAGE_EXTERNAL_STORAGE`
("All files access"). Google Play restricts that permission to file managers,
backup tools and antivirus apps; a storage optimiser is not on the allowed list
and would be rejected. Scoped storage / SAF can grant folders one at a time,
but cannot reliably replace files outside those grants, and asking a user to
pick thirty folders is not "one big button".

farba distributes from Codeberg (`farba.codeberg.page`), which pairs naturally
with F-Droid and direct APK releases.

## Decision

- Request `MANAGE_EXTERNAL_STORAGE`, with a plain-language explainer before the
  system settings screen, and a re-check on resume.
- If the permission is missing, the app still scans nothing and says why; it
  never silently does a partial job.
- Distribute via **Codeberg releases** and **F-Droid**; do not target Google
  Play.
- **No `INTERNET` permission** in release builds. This is a privacy claim we can
  enforce mechanically.
- Android/data and Android/obb remain inaccessible (OS-enforced); they are
  excluded from the scan and reported as such.

## Consequences

- The one-tap promise holds: every media file on shared storage is reachable.
- Play is off the table unless the product changes shape (SAF-only mode). That
  is a product decision, recorded in `open-questions.md`.
- F-Droid review requires justifying the permission and keeping the build
  reproducible; both are easier with no native blobs (ADR 0002) and no network.
- Users who sideload get the same APK as F-Droid; we sign with one release key.

## Alternatives considered

- **SAF-only** — Play-compatible, but cannot replace originals outside granted
  trees and degrades the core promise to "compress into a new folder".
- **Shizuku/root** — grants broader access without the scary permission, but
  requires a second app or a rooted device; a niche within a niche.
- **`MANAGE_EXTERNAL_STORAGE` plus Play** — not viable; the permission is
  policy-restricted, and a rejected listing wastes months.
