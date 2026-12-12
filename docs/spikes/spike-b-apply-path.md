# Spike B: Apply-path measurement on a headless dev server (issue #19)

**Status:** complete — feeds gate G0 (§31.20) and the §31.18 "value of c"
question: how much of a block write's cost splits between the raw write,
lighting, block entities and client packets.

**Date:** 2026-12-06, 19:28–19:31 UTC (final fixed-seed runs).
**Environment:** Linux x64 dev workstation, OpenJDK 21, Minecraft 1.21.11 +
NeoForge 21.11.48 dedicated dev server (`:adapter:runServer`), world seed
fixed via `level-seed=123456`, `level-type=normal`, `generate-structures=true`.
One run per variant; no confidence intervals (single-sample spike).

**Note (#90):** the harness described below (`ApplyPathSpike`, gated by `delta.spike.b`/
`DELTA_SPIKE_B`) was removed with the completed spike — this document is the historical
record of how the measurement was run, not runnable instructions.

## Harness

- Location: `adapter/src/main/java/com/aomarai/delta/spike/ApplyPathSpike.java`
  (adapter main source — the spike needs the live server by definition, so it
  cannot live in core or `:benchmarks`). Dev scaffolding, gated and removed
  after the spike per §18.7.
- Gating: `DeltaMod` registers the spike on `NeoForge.EVENT_BUS` only when the
  `delta.spike.b` system property or the `DELTA_SPIKE_B` env var is set
  (value = variant name, case-insensitive).
- Area: 128×128 footprint, 4 section layers from y=-60 → 256 sections ×
  4096 blocks = 1,048,576 writes per variant. Variant regions are disjoint
  (`xOffset = variant.ordinal()*256`), though each variant runs on a wiped
  world anyway.
- Phases: preload (64 chunk columns via synchronous `level.getChunk`) →
  write (one section per server tick) → done. `ServerTickEvent.Post` gaps are
  histogrammed per phase; the write-phase distribution is the deliverable.
- Stop mechanism: `Runtime.getRuntime().halt(0)` after the DONE log line
  (see operational findings F7).

### Variants

| Variant | Per-block work |
| --- | --- |
| BASELINE (V1) | `level.setBlock(pos, STONE, 0)` — flags 0, incl. chunk dirty-marking + heightmap maintenance (see limitation L1) |
| LIGHTING (V2) | same + `UPDATE_NEIGHBORS \| UPDATE_CLIENTS` |
| BLOCK_ENTITIES (V3) | CHEST instead of STONE + V2 flags; manual `ChestBlockEntity` fallback if `getBlockEntity` returns null |
| PACKETS (V4) | STONE + V2 flags + inline `ClientboundBlockUpdatePacket` serialization (`STREAM_CODEC.encode` into a fresh `RegistryFriendlyByteBuf(Unpooled.buffer())`, then `release`) |

Variant→bucket mapping (the §31.18 split): V1 = raw write; V2−V1 = lighting +
neighbor/client flags; V3−V2 = block entity; V4−V2 = per-packet serialization.
Packet serialization here is an **upper bound**: a fresh buffer per packet and
inline encoding, while production sends updates batched on the network thread
(out of scope for this spike).

## Methodology controls

- **Fixed world seed.** Each variant gets a freshly generated world
  (`rm -rf world*`) from the same seed, so terrain composition is identical
  and variant deltas isolate the flags. Random-seed runs swung the absolute
  baseline cost by ~8% (7729 vs ~8422–8496 ms) and even flipped the sign of
  the packets delta (V4 measured *below* V2) — uncontrolled terrain noise
  swamps small deltas.
- **Fresh world per variant**, same seed: identical old-state at every
  position.
- Write times measured inside `writeStep` (nanos around the 4096-block loop);
  tick-gap histograms measured from `ServerTickEvent.Post`.

## Results (fixed seed 123456, one run per variant)

| Variant | totalWriteMs | avg ms/section | µs/block | writeTick p50 | p90 | p99 | max | preloadTick p50 | p99 | bePlaced |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| BASELINE | 7728.9 | 30.19 | 7.37 | 26.03 | 66.63 | 102.61 | 306.37 | 358.55 | 823.45 | 0 |
| LIGHTING | 9054.4 | 35.37 | 8.64 | 28.83 | 74.92 | 126.19 | 522.39 | 383.52 | 884.71 | 0 |
| BLOCK_ENTITIES | 9996.1 | 39.05 | 9.53 | 34.91 | 91.70 | 114.22 | 640.22 | 360.37 | 698.48 | 0 |
| PACKETS | 9673.7 | 37.79 | 9.23 | 29.56 | 82.43 | 122.98 | 865.44 | 385.58 | 947.45 | 0 |

Deltas (256 sections each):

- Lighting (V2−V1): **+1325.5 ms** = +5.18 ms/section (+17.2% vs V1)
- Block entities (V3−V2): **+941.7 ms** = +3.68 ms/section (+10.4% vs V2)
- Packet serialization (V4−V2): **+619.3 ms** = +2.42 ms/section (+6.8% vs V2)
  ≈ **0.59 µs/packet** upper bound (1,048,576 packets)

Projection: a 1M-block edit costs ≈ 7.7 s (V1) to ≈ 10.0 s (V3) of pure
write time on this hardware — irrelevant if spread across ticks (M4),
fatal if done in one tick.

## Findings

1. **Java's setBlock path is fast enough at the kernel level.** Steady-state
   raw write ≈ 7.4 µs/block; no native kernel is indicated by these numbers
   (confirms spike A's conclusion from the server side).
2. **Lighting/flags are the largest add-on** (+17.2%): neighbor updates and
   client-flag bookkeeping cost more than everything else combined per block.
   Batched finalization per section (AGENTS.md performance rules) is what
   keeps this bounded in production; per-block flag overhead is real but
   modest.
3. **Block entities add ≈ +3.7 ms/section (+10.4%)** for chest writes.
   `bePlaced=0` in every run: vanilla `setBlock` **does** create the
   `ChestBlockEntity` (the `hasBlockEntity()` path in `LevelChunk.setBlockState`),
   so the manual fallback (`setBlockEntity` + `setChanged`) never fired. The
   earlier assumption that `setBlock` never creates BEs was wrong; the
   fallback stays as defensive code for modded/edge cases.
4. **Per-packet serialization is cheap** (≈0.59 µs/packet upper bound, +6.8%
   over V2). Production sends updates batched on the network thread, so the
   real per-block packet cost is lower than measured here.
5. **Tick distribution — write phase is tick-safe.** Steady-state section
   writes fit a 50 ms tick (p50 26–35 ms per 4096-block section); tails
   (p99 ≈ 100–126 ms, max 306–865 ms) are GC + JIT compile events. The M4
   scheduler must stay budget-aware for the tail, but per-section writes do
   not need sub-tick slicing at this scale.
6. **Preload is the real per-tick freeze risk.** Synchronous chunk-column
   loads cost p50 ≈ 360–385 ms, p99 ≈ 700–950 ms per tick — 7–19× a 50 ms
   tick. Chunk preloading must be budgeted/async (ticket-based), never a
   sync `getChunk` loop in a tick handler; this feeds ADR-18 (skip and
   report ungenerated chunks) and the M4 scheduler design.
7. **Harness operational findings** (recorded so future spike runs do not
   rediscover them):
   - A Gradle **daemon** born with `DELTA_SPIKE_B=baseline` in its env leaks
     that value to every later variant (forked server JVMs inherit the
     daemon's env). Use `--no-daemon`.
   - The **configuration cache** froze the variant env the same way: a cached
     entry built under one variant re-ran every later variant as that
     variant. Use `--no-configuration-cache` for variant sweeps.
   - `System.exit(0)` **hangs**: NeoForge shutdown hooks deadlock (the
     empty-server pause interferes) and the JVM stays alive holding port
     25565 and `world/session.lock`, so every later run dies with
     `DirectoryLock$LockException` + `FatalStartupException`.
     `Runtime.getRuntime().halt(0)` bypasses the hooks; all measurements are
     already flushed (logback `immediateFlush`), and world persistence is
     irrelevant for a spike.
   - Random world seeds swing absolute write cost ~±8% and can flip small
     variant deltas; fixed `level-seed` is required for cost decomposition.

## Limitations

- **L1: heightmap maintenance is folded into V1.** `Level.setBlock` performs
  dirty-marking and heightmap updates internally; isolating their cost would
  require ChunkAccess internals not exposed to the spike. V1 is therefore
  "raw write incl. bookkeeping", the only bucket achievable without game
  internals.
- **L2: single run per variant** — no variance estimates; deltas > ~5% are
  meaningful on this hardware, smaller ones (notably the packets delta) are
  order-of-magnitude statements only.
- **L3: packet serialization is an upper bound** (fresh buffer + inline
  encode per packet; production batches on the network thread).
- **L4: chest BEs only.** One BE type exercised; modded BE payloads (M6) may
  cost more.
- **L5: debug console logging is on** (`forge.logging.console.level=debug`),
  which inflates startup (~13 s mod load) but not the measured write phase
  (no logging inside `writeOne`).

## G0 input (§31.20)

Spike B answers the §31.18 "value of c" question with a controlled split:
raw write 7.4 µs/block, lighting +1.3 µs, block entities +0.9 µs, packet
serialization +0.6 µs (upper bound). Together with spike A (Java sufficient,
allocation-free hot paths) and spike C (streamed generation memory profile),
this is the evidence base for the G0 verdict recorded in #21.
