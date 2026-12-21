# Documentation

This directory is the project's memory. Anything we decide that a future
contributor could reasonably question gets written down here, with the reason
and the alternatives we rejected.

## Layout

| Path | What lives there |
| --- | --- |
| `decisions/` | Architecture decision records (ADRs), numbered, never deleted |
| `architecture.md` | How the app is put together: layers, data flow, state machine |
| `testing.md` | Test strategy, fixtures, how to run things |
| `diagnostics.md` | Developer-mode report schema, output paths and privacy |
| `device-matrix.md` | What has actually run on real phones, and known constraints |
| `references.md` | Upstream projects examined, and what we took from each |
| `roadmap.md` | What ships in which version |
| `open-questions.md` | Decisions still waiting on the product owner |

Test code and fixtures live at the repository root in `tests/` (ADR 0008).

## How decisions are recorded

Every non-obvious choice becomes an ADR in `decisions/`, using this shape:

```
# NNNN — Short title

Status: proposed | accepted | superseded by NNNN
Date: YYYY-MM-DD

## Context
What forced a decision. Facts, constraints, numbers.

## Decision
What we do, in one or two sentences, then the specifics.

## Consequences
What gets easier, what gets harder, what we now owe the user.

## Alternatives considered
What we did not pick and why. This is the part that saves future time.
```

Rules:

- One decision per ADR. If it needs two titles, it is two ADRs.
- ADRs are append-only. To change a decision, write a new one that supersedes
  the old one and update the old one's `Status` line.
- If a decision is reversed because it was wrong, say so plainly in the new ADR.
  The record is more useful honest than tidy.
- Numbers are never reused.

## Product principles

These are not decisions, they are the lens we check decisions against:

1. **Never lose a file.** A smaller photo is worthless next to a missing one.
   Every write is verified before it replaces anything.
2. **Say the true number.** If a file cannot shrink without visible damage, the
   app says so instead of shrinking it anyway.
3. **No surprises.** The user knows what will be touched, what it costs, and how
   to stop it — before the run starts.
4. **The phone stays usable.** Compression is a background chore, not a reason
   to lock the device or cook the battery.
5. **Nothing leaves the device.** No telemetry, no network permission, no cloud.
