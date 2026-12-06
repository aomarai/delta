# ADR-010: Kotlin in non-core modules

- **Status:** Decided — deferred; Java-only for v1 (2026-12-06)
- **Related:** ADR-01 (Java engine), design doc §18.8, AGENTS.md decision register

## Context

The design doc left the use of Kotlin in non-core modules open (ADR-10, "revisit
before M1"). M0 landed a pure-Java Gradle skeleton, and M1 is about to add the
core kernel (palette, section deltas, selections, fill op) that every later
module builds on. The toolchain decision — Kotlin plugin, version-catalog
entries, CI lint/analysis steps — affects all leaf modules (`client`, `server`,
`network`, `adapter`).

Constraints already fixed elsewhere:

- ADR-01: engine in Java for v1; **core stays Java regardless of this decision**.
- AGENTS.md: "no preview features in shipping code. Kotlin is undecided (ADR-10);
  if used, limit it to leaf modules and keep core in Java."

## Decision

**Defer Kotlin.** v1 ships Java only in every module. Kotlin remains admissible
later for leaf modules (client UI, for example) only if a concrete need arises.

Rationale:

1. Nothing in the M1 scope or the design doc's hard requirements (determinism,
   immutability, primitive-array hot paths, typed errors) needs a Kotlin
   feature; all of it is directly expressible in Java 21.
2. Adding the Kotlin toolchain now means new pinned dependencies (supply-chain
   rules apply), extra CI steps (second compiler, ktlint/detekt), and a second
   style and nullness-annotation surface to enforce (§28.2) — cost without a
   corresponding benefit this early.
3. Deferral is cheap to reverse: adopting Kotlin in a leaf module later breaks
   no M0/M1 decision, no wire format (§20), and no module boundary.

## Revisit triggers

- M5 client preview work begins and a Kotlin-specific library is a real
  requirement (then: leaf module only, core untouched).
- Java tooling becomes a concrete blocker for a leaf module's needs.
- Never for `core` — that boundary is fixed by ADR-01.

## Consequences

- No Kotlin Gradle plugin or version-catalog entries are added during M0–M1.
- Decision register entry ADR-10 moves from `Open` to `Deferred (Java-only v1)`.