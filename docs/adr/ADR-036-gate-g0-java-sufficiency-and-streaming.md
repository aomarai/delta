# ADR-036: Gate G0 — Java sufficiency and per-section streaming soundness

- **Status:** Decided — proceed as designed (2026-12-07)
- **Related:** design doc §31.20 (G0 gate), §18.5, §20, ADR-01, ADR-02, ADR-16,
  ADR-21; issues #18–#20; `docs/spikes/spike-a-core-compute.md`,
  `docs/spikes/spike-b-apply-path.md`, `docs/spikes/spike-c-streamed-generation.md`

## Context

G0 (§31.20) must be answered early in M1, before the apply-path design is
committed: *"Is Java sufficient, and is per-section streaming sound?"* The
evidence base is the three M1 spikes, each timeboxed and recorded in-repo:

- **Spike A** — core compute kernels under JMH (fill, composition, transforms,
  palette remap, section encoding).
- **Spike B** — apply path on a headless NeoForge dev server, decomposing the
  per-write cost into baseline / lighting / block entities / client packets.
- **Spike C** — memory and GC during streamed section generation at 10M and
  100M blocks (pure JVM, bounded history window, append-only spill).

## Evidence

**Java is sufficient for every named kernel (Spike A).** Composition's only
allocation on the hot path is 12 B/position; dense invert is effectively free;
RLE encoding is ~18× faster than scatter; large palettes show no penalty; no
cold-start cliff. Super-linear scatter past 1M positions is cache/TLB-bound and
avoided by section-contiguous layouts — a layout choice, not a language limit.

**The apply path is tick-safe per section; chunk preload is the real freeze
risk (Spike B, fixed seed).** Write-phase cost per 4096-block section:
baseline 30.2 ms (p50 26.0), +5.2 ms with lighting flags, +3.7 ms with block
entities, +2.4 ms with client packets (~0.59 µs/packet). Synchronous chunk
preload runs p50 360–385 ms, p99 700–950 ms — 7–19× a 50 ms tick. The M4 tick
budget scheduler and ADR-18 (skip-and-report ungenerated chunks) are therefore
load-bearing, not optional.

**Per-section streaming is sound (Spike C).** Retained heap after GC is 1.5 MB
at both 10M and 100M blocks — O(historyCapacity), not O(totalBlocks). 100M
blocks produce 9 young GC pauses totaling 9.4 ms (0.036% of elapsed), max
1.54 ms, and no allocation-driven full GCs. Spill volume is linear at 16,388
B/section (~400 MB scratch per 100M-block edit). Deterministic fields reproduce
exactly across hosts.

## Decision

**Proceed as designed.**

1. No unit-size adjustment: the 4096-block section remains the scheduling and
   encoding unit.
2. No lighting-strategy change: vanilla-flagged writes with batched
   finalization (AGENTS.md performance rules) match the measured +5.2 ms/section.
3. No native-kernel investigation. ADR-21's conformance suite and pure-Java
   fallback remain preconditions for any native kernel proposed later (§18.5).

## Consequences

- ADR-01 status moves to **Validated** (register updated).
- ADR-02: the §20 field layout (descriptor tables, KEEP entry 0, per-section
   palettes) is consistent with the measured kernel costs; the standing clause
   *"revisit when benchmarks show a better layout"* stays in force. Golden hash
   tests (#26) will add the cross-platform determinism half of the evidence
   before M1 exit.
- ADR-16 (streamed, section-ordered patch generation) is confirmed sound at
   100M blocks. M4 must bound spill per operation (truncate after apply; never
   retain ~400 MB of scratch per session).
- Spike B's preload numbers feed the M4 scheduler design and validate ADR-18's
   default (skip and report; generation is admin-only).
- All numbers are directional — single runs on dev hardware — not contractual.
  Benchmark regression gates (§27.4) track them from M4 onward.

## Revisit triggers

- A named kernel becomes a measured bottleneck after M4 → native investigation
  only per §18.5 and ADR-21.
- Golden hash tests (#26) expose platform-dependent divergence in encoding
  choices.
- A disk-backed production spill target proves I/O-bound at a scale that changes
  the streaming design.
