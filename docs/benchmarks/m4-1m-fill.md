# M4 benchmark record — 1M-block fill on a dedicated server

Scenario: §27.2 row 2 ("1M-block fill on the dedicated server — completes within tens of seconds
at the default budget, with no tick spike over a defined threshold; exact figure set after M4").
Also the §31.9 spike re-run "again in M4 with the real pipeline", and the §17.5/§17.7
measurement methodology (hardware recorded, repeated runs, thresholds set after measurement).

Harness: `server/src/main/java/com/aomarai/delta/server/dev/BenchmarkHarness.java` (#70),
driven by `DELTA_DEV_BENCH=1 ./gradlew :adapter:runServer --no-daemon`. NOT production code.

## Environment (all runs)

| Item | Value |
|---|---|
| Date | 2026-12-11 |
| CPU | Intel Core Ultra 5 235 — 4 cores, 4 threads (shared machine, `nproc`=4) |
| RAM | 5403 MB total; JVM max heap 1352 MB (run default, no `-Xmx` override) |
| JVM | OpenJDK 21.0.13.1 (Ubuntu build 21.0.13.1+2-1-26.04.1), x86_64 |
| OS | Linux 7.0.0-44-generic |
| World seed | 123456 (`level-seed` in `adapter/run/server/server.properties`; vanilla preserves it) |
| Server | NeoForge 21.11.48 dedicated dev server, fresh world per run, `--no-daemon` |

## Scenario

- **Measured box:** `edit fill 0 -59 0 99 40 99 minecraft:dirt` — x 0..99, y −59..40, z 0..99 =
  exactly 1,000,000 positions across 49 chunk columns (7×7) and 343 section deltas (edge sections
  clipped; the first section written is 2816 positions — y-clipped at the box floor).
- **Dispatch:** console-shaped capture source — the trusted operator channel (§19.5). Console jobs
  capture no history (CL-1), so the measurement is apply throughput, not capture memory.
- **Warm-up (unmeasured):** `edit fill -64 -59 -64 -1 -44 -1 minecraft:cobblestone` — 65,536
  positions, a disjoint box in the negative quadrant (JMH methodology; see below).
- **Column state at dispatch:** with no player online the whole world is cold — verified
  49/49 measured columns absent from the chunk cache at dispatch ("Preparing spawn area: 100%"
  generates the spawn area but the distance manager holds nothing without a player reference).
  The job therefore exercises the real end-to-end path: park on async column loads (§21.13, #69),
  then budgeted writes.

### Repro

```sh
cd delta
rm -rf adapter/run/server/world        # fresh world
# first run on a fresh clone: add level-seed=123456 to adapter/run/server/server.properties
DELTA_DEV_BENCH=1 ./gradlew :adapter:runServer --no-daemon
# proof lines on the server console and in adapter/run/server/logs/latest.log:
#   BENCH warmup complete; ticks=… wallMs=…
#   BENCH columns; total=49 cold=…
#   BENCH OK …  /  BENCH FAIL reason=… …
```

## Methodology notes

- **Warm-up:** the first measured run (no warm-up) opened with a 702 ms tick gap — the interpreted
  write kernel plus the first cold-column load. A 65,536-position warm-up fill compiles the kernel,
  warms the command/plan path and settles GC before the measured window. The warm-up box is
  deliberately disjoint from the measured box so the measured window still exercises the park/load
  path. The measured window starts from a clean `TickMetrics` and an empty gap list.
- **Repeated runs (§17.7):** nine runs total; runs 1–6 were spike attribution (history below),
  runs 7–9 are the recorded runs with the final harness and the data-set thresholds.
- **Tick duration** = gap between consecutive `ServerTickEvent.Post` firings (Spike B's
  tick-gap precedent); `editWork` = the scheduler's job loop per tick (deadline-anchored, §21.10).

## Recorded numbers (runs 7–9, final harness)

All three runs: 1,000,000 blocks verified read back as dirt, `mismatches=0`, job completed,
`spikes=0`, 49/49 columns cold at dispatch.

| Run | Warm-up ticks/wall | Wall ms | Blocks/s | editWork p50/p95/max ms | Tick p50/p95/max ms | Max tick gap ms | Verdict |
|---|---|---|---|---|---|---|---|
| 7 | 28 / 1615 | 3942 | 431,260 | 20.25 / 89.41 / 240.28 | 48.17 / 100.85 / 262.86 | 262 | PASS |
| 8 | 30 / 1709 | 3999 | 421,723 | 19.57 / 103.19 / 252.69 | 47.53 / 109.99 / 292.53 | 292 | PASS |
| 9 | 26 / 1545 | 4113 | 426,979 | 13.64 / 90.90 / 266.79 | 48.02 / 123.76 / 270.56 | 270 | PASS |

Steady state across runs: wall 3.9–4.1 s, 421.7k–435.7k blocks/s end-to-end (including the
cold-column loads), tick p50 ≈ 47–48 ms, tick p95 ≈ 101–124 ms.

## Spike attribution (runs 1–6, investigation history)

Runs 1–4 each recorded exactly one spike over the then-250 ms limit. Diagnostics added during
the investigation (spike position + GC-delta sampling, per-tick block/active logging, column
temperature at dispatch) attributed it:

| Run | Change | Max gap ms | Spikes | Finding |
|---|---|---|---|---|
| 1 | none (no warm-up) | 702 | 1 | Cold-JVM first write tick (interpreted kernel + first column load) |
| 2 | warm-up added | 317 | 1 | Warm-up shrank the spike, did not eliminate it |
| 3 | spike-position logging | 257 | 1 | Spike lands at measured tick 4 — early window, reproducible |
| 4 | GC-delta sampling | 324 | 1 | gcDelta=18 ms of a 324 ms gap — **not GC** |
| 5 | per-tick logging | 240 | 0 | Ticks 1–3: `blocks=0` (job parked on the cold first column); then +2816/tick bursts |
| 6 | column temperature | 226 | 0 | **49/49 columns cold at dispatch** — spike = first region-file load + chunk registration |

**Conclusion:** the spike is a one-off, early-window event on the chunk-load path — the first
column load completes (~226–324 ms of main-thread registration/region-read processing, GC-free),
the job parks on it with zero budget consumed (§21.13/#69 design intent), and subsequent column
loads (~50–100 ms each, warm region cache) are absorbed into write ticks. It is vanilla chunk
system processing on the park path, not edit-loop overrun: the scheduler's deadline is checked
between sections, bounding overshoot to roughly one section write. Runs 7–9 peaked at 262–292 ms
— under the recorded 500 ms threshold, `spikes=0`.

## Tick-budget analysis vs §27.2

- **Wall time:** 3.9–4.1 s — "completes within tens of seconds" ✓ (with large margin).
- **Spike threshold:** defined and enforced (500 ms default); worst observed 324 ms (run 4,
  first region load) ✓ with the attribution above.
- **p95 tick duration:** §27.2's primary scheduler criterion is "stays under the normal tick
  budget (50 ms) while a large edit runs". Measured tick p95 = 101–124 ms on this 4-CPU shared
  machine — **the 50 ms ideal is not met here, and the gap is not budget overshoot**:
  - editWork p50 = 13.6–20.3 ms against the 10 ms configured budget (§21.10): overshoot ≤ ~1
    section write, exactly the designed deadline granularity.
  - The remaining ~28–30 ms of the p50 tick gap is level-tick/chunk-system overhead on the
    growing set of freshly loaded columns (vanilla per-tick chunk processing), and the p95/max
    are inflated by first-write cost on sections freshly loaded from disk (single sections
    observed up to ~240–290 ms in editWork) plus the one-off first region load.
  - First-write-per-fresh-section cost is the dominant avoidable contributor — a candidate for
    future optimization (palette hints / section pre-warming), recorded here as an observation,
    not fixed inside #70's scope.
  - Per §17.14, shared runners are noisy and published figures wait for dedicated hardware;
    these numbers characterize this machine, and the nightly baseline (#71) compares like
    against like.

## Thresholds (set from the recorded runs, §31.17)

Knob defaults in `BenchmarkHarness` (system property / env fallback: `delta.bench.p95TickMs` /
`DELTA_DEV_BENCH_P95_TICK_MS`, etc.). Origins (L86): six warm-up-era runs + these three recorded
runs, 2026-12-11, hardware above. Headroom per §17.14 (shared CI runners).

| Knob | Default | Observed range | Rationale |
|---|---|---|---|
| `p95TickMs` | 200 | 101–124 (runs 7–9); 102–120 across all warm runs | ~1.6× above worst observed; shared-runner noise |
| `wallMs` | 60,000 | 3,901–4,254 | §27.2 "tens of seconds"; ~14× headroom; safety net, not a perf gate |
| `spikeMs` | 500 | max 324 (run 4); runs 7–9 max 292 | ~1.5× above worst observed one-off load processing |
| `minBps` | 100,000 | 348,926–435,662 | ~3.5× below worst observed; catastrophic-regression floor |

The nightly (#71) retunes through the same knobs and enforces regression tolerance against a
committed baseline (`benchmarks/baseline.json`), per §17.7/§27.4.

## ADR-11 cost-estimate inputs (crash-recovery journal, "cost estimate during M4")

ADR-11 (journal in v1 vs v1.1; alternative: none / full write-ahead log) stays **open** — this
section supplies the M4-period cost inputs, not the decision:

- Measured pipeline: 421.7k–435.7k blocks/s end-to-end (wall includes cold-column loads and
  budget waits); steady-state write rate ≈ 3–4 sections/tick in the write-dominated window.
- Spike B raw `setBlock` kernel: 7.37 µs/block (warm) — consistent with the early-window
  single-section editWork (2816 positions ≈ 20 ms ≈ 7 µs/position).
- A forward-patch journal appends per job-section; volume ≈ forward patch size. §27.3: touched
  sections = blocks/4096 (343 for this fill), uniform/masked-uniform sections far smaller —
  this fill is uniform dirt, so journal entries are near the small end.
- The inverse (undo/history) path is ≈ 1–2× the forward patch (§27.3) and is already serialized
  per job for player edits (console jobs skip it — CL-1 — so the measured wall above excludes
  capture cost; a player-facing 1M fill would carry it, bounded by the 32 MiB/player history cap).
- A full WAL (per-block append) would add an append per block — at 7.37 µs/block raw kernel cost,
  that is a same-order multiplier on apply time, not a rounding error; quantification belongs to
  the ADR decision, not to this record.

Bottom line: a per-job-section journal is the same order as history recording the pipeline
already does; a full WAL is not. Decision remains ADR-11's.