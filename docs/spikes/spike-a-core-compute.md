# Spike A — Core Compute Feasibility (JMH)

**Issue:** #18 · **Design refs:** §18.7 (spikes), §21.9 (determinism), §20 (layouts) · **Status:** closed — superseded by the production core (#90)

**Closure (#90):** the results below were recorded and fed G0 (#21); the prototypes were
superseded by the production core (#23), and the JMH suite was removed with the `:benchmarks`
module. Production measurement is `BenchmarkHarness` + the nightly gate (#70/#71). This document
is kept as the historical record — the module and suite it describes no longer exist.

## Harness location decision (recorded)

The benchmark harness lives in an **in-repo `benchmarks` Gradle module**
(pure JVM, JMH, `src/jmh/java`). It is **not** a dependency of any shipped
artifact — `adapter`, `client`, `server`, and `network` never reference it,
and the mod jar contains no benchmark code. Rationale:

- Kernels under measurement must stay prototype-quality (spike, §31.9), so
  they must not leak into production modules or their dependency graph.
- An in-repo module keeps the JMH generator/runner pinned in the version
  catalog (supply-chain rules) and CI-compileable without extra infra.
- Benchmarks are nightly/non-blocking (§17.13): the PR checks never run them;
  `:benchmarks:jmhJar` + `java -jar` (or the `jmh` task) is the entry point.

The prototype kernels in `com.aomarai.delta.bench.Kernels` are **standalone
plain Java, not production core types**. Production patch/palette types land
in issues #22–#23 with the conventions in AGENTS.md (palette index 0 = KEEP,
encodings UNIFORM/MASKED_UNIFORM/SPARSE/DENSE/RLE).

## Position packing convention (spike)

`packed = (sectionIndex << 20) | localIndex`, `localIndex = (y << 8) | (z << 4) | x`
(12 bits used of 20). World state arrays are indexed `sectionIndex * 4096 + localIndex`.

## Benchmarks

| Class | Kernel | Measures |
|---|---|---|
| `FillBench` | `uniformFill` | uniform fill, 100K / 1M / 10M positions |
| `FillBench` | `maskedReplace10pct` | masked replace, 10% match over mostly non-matching region |
| `FillBench` | `noiseBrush` | sparse scatter over random palette states |
| `FillBench` | `rleApply` | RLE run-list apply (~1% of positions as runs) |
| `CompositionBench` | `composeSparse2x500k` | merging two 500K sparse patches (allocates merged output) |
| `CompositionBench` | `invertDense` | dense-patch inverse with no-op skip (pre-allocated output) |
| `TransformBench` | `rotateTransform` | 90° Y-rotation of 100K / 1M positions |
| `PaletteRemapBench` | `paletteRemap` | state-id remap, 16-entry vs 4096-entry mapping, 1M ids |

Run config (reduced, this machine): `-f 1 -wi 2 -i 3 -r 1s -w 500ms -prof gc`,
JDK 21.0.13, `-Xmx2g`. Allocation figures are `gc.alloc.rate.norm` (B/op).

## Results

Reduced config (this machine): `-f 1 -wi 2 -i 3 -r 1s -w 500ms -prof gc`, JDK
21.0.13, `-Xmx2g`. Time = ms/op; alloc = `gc.alloc.rate.norm` (B/op).

| Benchmark | N | Time (ms/op) | Alloc (B/op) |
|---|---|---|---|
| `uniformFill` | 100K | 0.106 ± 0.051 | 0.73 |
| `uniformFill` | 1M | 1.532 ± 0.582 | 10.5 |
| `uniformFill` | 10M | 43.530 ± 6.199 | 290.3\* |
| `maskedReplace10pct` | 100K | 0.035 ± 0.002 | ~0.7 |
| `maskedReplace10pct` | 1M | 1.043 ± 0.018 | 7.2 |
| `maskedReplace10pct` | 10M | 12.381 ± 4.412 | 84.7\* |
| `noiseBrush` | 100K | 0.110 ± 0.058 | 0.76 |
| `noiseBrush` | 1M | 1.603 ± 0.154 | 11.0 |
| `noiseBrush` | 10M | 42.657 ± 7.232 | 285.7\* |
| `rleApply` | 100K | 0.014 ± 0.003 | ~0.7 |
| `rleApply` | 1M | 0.147 ± 0.008 | 16.0 |
| `rleApply` | 10M | 2.334 ± 0.114 | 16.0 |
| `composeSparse2x500k` | 1M merged | 5.077 ± 2.318 | 12,000,091 (real) |
| `invertDense` | 4096/section | 0.001 | ~0.24 |
| `rotateTransform` | 100K | 0.031 ± 0.001 | ~2.6 |
| `rotateTransform` | 1M | 0.384 ± 0.028 | 2.6 |
| `paletteRemap` (16) | 1M | 0.209 ± 0.032 | 1.44 |
| `paletteRemap` (4096) | 1M | 0.213 ± 0.017 | 1.47 |

\* At 10M the ops/iteration is tiny (~23), so the gc profiler's attribution is
dominated by JIT-compiler allocations, not the kernel: by inspection every
fill/brush/transform kernel writes only into pre-allocated arrays and
allocates nothing in its loop. Treat 10M-scale alloc rows as noise.

## Findings feeding G0 (#21)

1. **Java is sufficient for core compute.** Every section-scale operation is
   sub-millisecond to low-tens-of-milliseconds on a plain JVM. Even the worst
   case here (10M-position random-scatter fill/brush, ~43 ms) is a one-off
   bulk op; production writes are section-local (§20), so per-tick working
   sets stay small. No native code needed — supports ADR-01's Java-only v1
   (full G0 verdict also needs #19 server-write costs and #20 memory).
2. **Composition is the only genuinely allocating hot path:** 12 B/position
   (≈12 MB per 1M-position merge) from building output arrays. Mitigations
   for the production types (#23): section-local composition keeps arrays
   small (ADR-02), reuse output buffers, and encoding-aware merges (RLE run
   lists merge without per-position arrays).
3. **Dense-patch inverse is nearly free:** ~1 µs per section, ~0 alloc with
   pre-allocated outputs and no-op skipping → undo via dense snapshots is
   cheap; the inverse-patch convention (§AGENTS.md) is affordable.
4. **Encoding choice dominates fill cost:** RLE apply is ~18× faster than
   per-position uniform scatter at 10M (2.3 ms vs 43.5 ms). A production
   UNIFORM apply at section granularity (one state per section) will be even
   cheaper than this spike's per-position kernel.
5. **Palette remap shows no large-palette penalty** (0.209 vs 0.213 ms at 1M
   ids; 1.44 vs 1.47 B/op): table lookup scales; no special-casing needed.
6. **Cold vs warm:** first-call penalty ≤ ~20% (composition only, from
   output-array first touch); everything else is within noise between warmup
   iteration 1 and steady state — no cold-start cliff that could blow a tick
   budget.
7. **Scaling caveat:** uniform scatter is super-linear past 1M (1.5 → 43.5 ms
   for 10× N) from cache/TLB misses on random section access. Production
   §20 layouts are section-contiguous, which avoids this; chunked processing
   (ADR-02) keeps the spike's caveat irrelevant at scale.