# Spike C — Memory and GC during streamed generation

Issue: #20 (M1). Status: complete. Timebox honored: harness + two scales, single day.

**Note (#90):** the harness below (`StreamedGenerationSpike` in the now-deleted `benchmarks`
module) and its `Run:` command are a historical record — the module was removed with the
completed spike, so the instructions are no longer runnable.

## Question

Does per-section streaming generation keep memory bounded and GC pauses negligible as the
edited volume grows — i.e. is the "stream sections through a bounded history window, spill
evicted sections to disk" design sound at 10M and 100M blocks? This is G0 evidence for the
design doc's §31.20 gate ("is per-section streaming sound?").

## Decision: pure JVM, no server context

Generation and history spilling are core-side concerns; neither needs a running server,
world, or client. The spike therefore runs as a plain `java` process against the
`benchmarks` module — no `:adapter` boot, no world, no daemon/config-cache pitfalls
(see spike B doc for why those matter when a server *is* involved).

## Harness

`benchmarks/src/main/java/com/aomarai/delta/bench/StreamedGenerationSpike.java`
(`src/main`, not `src/jmh`: standalone main class, run with `java -cp`).

- Streams `totalBlocks` blocks as 4096-block sections (`SECTION_SIZE = 4096`).
- Deterministic content: per-section seed `0x5DEECE66DL + sectionIndex` stepped through an
  LCG; no global RNG, no clocks, no thread ids — reproducible across hosts and JVM runs.
- Bounded history window: at most `historyCapacity` (default 64) sections held in memory;
  evicted sections are appended to a single spill file as `int length + 4096 × int`
  = 16,388 B per section. The spill file is deleted after the run; its *size* is the
  measured artifact.
- Metrics: `ThreadMXBean` allocation bytes (alloc rate), `MemoryMXBean` heap sampling
  (heap before / peak used during run / heap after `System.gc()` ×2 + 100 ms sleep).
- One output line: `SPIKE-C totalBlocks=… sections=… historyCapacity=… spills=…
  spillBytes=… elapsedMs=… allocRateMBps=… heapBeforeMB=… peakUsedMB=… heapAfterGcMB=…`.

Run:

```
java -Xmx2g -Xlog:gc*:file=/tmp/gc-c-<scale>.log \
  -cp benchmarks/build/classes/java/main \
  com.aomarai.delta.bench.StreamedGenerationSpike <totalBlocks> 64
```

GC collector: G1 (default, `Using G1` in both logs).

## Results

Run on a 4-core host, JVM default G1, `-Xmx2g`, spill target `/tmp` (tmpfs):

| Scale | sections | spills | spillBytes | elapsedMs | allocRateMBps | heapBeforeMB | peakUsedMB | heapAfterGcMB |
|---|---|---|---|---|---|---|---|---|
| 10M | 2,442 | 2,378 | 38,970,664 | 2,585.1 | 16.3 | 2.1 | 30.9 | 1.5 |
| 100M | 24,415 | 24,351 | 399,064,188 | 26,249.2 | 16.0 | 2.1 | 52.9 | 1.5 |

Deterministic fields (`sections`, `spills`, `spillBytes`) match an earlier run on a
faster host exactly; `elapsedMs`/`allocRateMBps` scale with host speed (the earlier host
ran the same workload at 175 ms / 1.5 s and 230–261 MB/s alloc rate — total allocated
bytes were identical, ≈ sections × 16 KiB). Heap-flatness and GC behavior are
host-independent; wall time is not.

GC pauses (young = G1 evacuation pauses caused by allocation; full = harness `System.gc()`):

| Scale | young pauses | young total | young max | full (harness) | young total / elapsed |
|---|---|---|---|---|---|
| 10M | 2 | 2.7 ms | 1.54 ms | 2 | 0.10% |
| 100M | 9 | 9.4 ms | 1.54 ms | 2 | 0.036% |

Young-pause heap transitions run 51M→2M: the heap is collected back to ~2 MB at every
evacuation, and post-run retained heap is 1.5 MB at *both* scales.

## Findings

- **F1 — Heap is flat in totalBlocks (the G0 answer).** Retained heap after GC is 1.5 MB
  at 10M and at 100M blocks. `peakUsed` (30.9 → 52.9 MB) tracks G1 young-generation
  turnover between collections, not retained state. Retained bytes are
  O(historyCapacity), not O(totalBlocks): per-section streaming with a bounded history
  window is sound.
- **F2 — GC pressure is negligible.** 100M blocks produce 9 young pauses totaling 9.4 ms
  (0.036% of elapsed), max 1.54 ms; zero allocation-driven full GCs. No pause-amplification
  risk from long generation runs.
- **F3 — Spill volume scales linearly and predictably.** 16,388 B/section; 38.97 MB @10M,
  399 MB @100M. On tmpfs, spill I/O is not a bottleneck; on disk-backed storage budget
  roughly the observed write rate (~15 MB/s mixed CPU/IO on this host) — a 100M-block
  edit's history would be ~400 MB of scratch, which the M4 scheduler should bound
  (spill + truncate per operation, not per session).
- **F4 — Allocation is O(sections), rate is flat.** One `int[4096]` per section; alloc rate
  constant across scales (16.3 vs 16.0 MB/s here). The generation hot path allocates one
  array per section and nothing per block.
- **F5 — Determinism verified across hosts and harness rebuilds.** `sections`, `spills`,
  `spillBytes` reproduce exactly; content derives from the per-section LCG seed only.

## Limitations

- **L1 — Simplified history semantics.** The window holds raw `int[4096]` arrays; the real
  design spills serialized section bodies plus metadata (encoding tags, descriptor tables).
  Same memory shape, slightly different per-section byte cost.
- **L2 — Single JVM configuration.** Default G1 at `-Xmx2g`; no tuning sweep (ZGC,
  different heap sizes, `-XX:+AlwaysPreTouch`).
- **L3 — Host-dependent wall time.** `elapsedMs`/`allocRateMBps` reflect this 4-core host;
  an earlier, faster host did the same work ~14× quicker. Only heap/spill/determinism
  fields are portable.
- **L4 — tmpfs spill target.** Production spill would land on world/disk storage; durable
  spill throughput is not measured here.
- **L5 — Single-threaded generation.** No concurrent chunk writes or lighting during the
  run; spike B covers the apply path's tick behavior separately.

## G0 input (§31.20)

**Proceed as designed.** Per-section streaming with a bounded history window and
append-only spill keeps retained heap flat (1.5 MB) and GC pauses negligible (≤ 9.4 ms
total at 100M blocks) — no native-kernel investigation is warranted for generation, and
the 4096-block section unit is confirmed. Spill volume (~400 MB per 100M blocks) is the
one number the M4 scheduler must bound per operation.
