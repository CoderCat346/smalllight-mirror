# 0014 — Network, downloadable models and compression libraries

Status: accepted
Date: 2026-12-21

## Context

The user asked to keep the app small and to download heavy optional assets, and
"the same goes for compression libraries", at app start. That conflicts with the
current stance in the manifest and the UI ("Nothing leaves your phone", no
INTERNET permission), so it needs an explicit rule instead of an accidental
permission.

Three different things are being conflated:

1. **Code** — codecs, PDF parsers, inference runtimes.
2. **Data** — model weights, dictionaries, lookup tables.
3. **User files** — photos, videos, PDFs.

They have very different risk profiles and different distribution rules.

## Decision

### 1. Code is never downloaded at runtime

Compression libraries and runtimes are dependencies, built into the APK and
shrunk by R8. Downloading executable code at runtime would:

- break F-Droid's reproducible-build and anti-feature rules (and likely Play's
  device-and-network-abuse policy);
- make every install depend on a server staying up, with no offline fallback;
- turn a compromised host into remote code execution on the user's phone;
- make the exact bytes of a build unverifiable.

The current heavy dependencies are accepted as build-time costs:
PDFBox-Android (~3 MB), LiteRT (~2–3 MB per ABI after splitting), Room, Compose.
If one of them ever becomes too large, the answer is an ABI split, a product
flavour, or a different library — not a runtime download.

### 2. Small model assets are bundled

Anything under roughly 5 MB is bundled in `assets/`. The FEQE enhancement model
is 196 KiB; bundling it costs nothing measurable, works offline, and keeps the
first Big Light run instant. A download step for something this small would add
failure modes (no network, captive portal, checksum mismatch) for no benefit.

### 3. Large model assets may be downloaded, with pinned identity

A future model that is too large to bundle (for example a 4× super-resolution
model, tens of megabytes) may be downloaded **on first use**, under these rules:

- HTTPS only, from a URL that identifies an immutable artefact (a release tag or
  commit, never `latest`);
- a SHA-256 pinned in the app; a mismatch deletes the download and refuses to
  load it;
- the download is user-visible, shows size and progress, and can be cancelled;
- it is stored in app-private storage, never in a shared folder;
- failure leaves the feature unavailable with a clear message; the rest of the
  app keeps working offline;
- the model's licence and source are shown in About / the third-party notices.

Models are data, not code: they cannot execute arbitrary native code, and a
corrupt or hostile model can at worst produce bad pixels in a feature the user
explicitly invoked. That is why this exception is acceptable where a code
download is not.

### 4. User files still never leave the phone

There is no upload path, no analytics, no crash reporting and no account. If an
INTERNET permission is added for a model download, the privacy copy changes from
"nothing leaves your phone" to "your files never leave your phone; the app may
download an optional model", and the manifest gains only `INTERNET`.

### 5. Current state: no INTERNET permission

v0.5 needs no network: the only model is 196 KiB and bundled, PDFBox and LiteRT
are build-time dependencies. The manifest therefore stays without `INTERNET`,
and `state_perm_body` keeps its "Nothing leaves your phone" wording. This ADR is
the gate for the day a larger model is adopted: that change must add the
permission, the copy, the pinned hash and the download UI in the same commit.

## Consequences

- The app stays fully functional in airplane mode, which matters for the "clean
  up before a trip" use case.
- A model update requires an app update, not a silent background download.
  Slower, but reproducible and auditable.
- The APK is larger than a download-on-first-run design would be. For the
  current dependency set this is a few megabytes; the trade is accepted.
- If a future model is downloaded, F-Droid will need the URL and hash in the
  build metadata, and the privacy statement must be updated before release.
