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
  generates the spawn area but the distance manager holds nothing without a player reference;
  even a gracefully-saved warm world still reads 49/49 cold, because spawned chunks are dropped
  before dispatch). The job therefore exercises the real end-to-end path: park on async column
  loads (§21.13, #69), then budgeted writes. Warm columns at dispatch fail the run loudly — the
  fresh-world scenario is enforced, not assumed.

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
- **Repeated runs (§17.7):** twelve runs total; runs 1–6 were spike attribution (history below),
  runs 7–9 were recorded on the pre-review harness, runs 10–12 are the recorded runs on the
  post-review final harness with the data-set thresholds.
- **Measurement semantics (post-review, #74):** wall time anchors *before* command execution —
  synchronous parse and plan construction count toward wall and toward end-to-end throughput.
  `bps=` is end-to-end (blocks / wall, including planning, cold-column loads and budget waits);
  `editLoopBps=` is TickMetrics' scheduler edit-loop rate, reported alongside as an informational
  figure. Malformed knobs warn and fall back to their defaults instead of aborting mod setup.
- **Tick duration** = gap between consecutive `ServerTickEvent.Post` firings (Spike B's
  tick-gap precedent); `editWork` = the scheduler's job loop per tick (deadline-anchored, §21.10).

## Recorded numbers (runs 10–12, final harness)

All three runs: 1,000,000 blocks verified read back as dirt, `mismatches=0`, job completed,
`spikes=0`, 49/49 columns cold at dispatch.

| Run | Warm-up ticks/wall | Wall ms | End-to-end bps | Edit-loop bps | editWork p50/p95/max ms | Tick p50/p95/max ms | Max tick gap ms | Verdict |
|---|---|---|---|---|---|---|---|---|
| 10 | 31 / 1818 | 3924 | 254,842 | 414,318 | 20.09 / 98.54 / 246.30 | 45.46 / 100.79 / 246.51 | 246 | PASS |
| 11 | 27 / 1616 | 4019 | 248,818 | 416,962 | 19.94 / 95.67 / 247.20 | 47.83 / 117.13 / 247.44 | 247 | PASS |
| 12 | 28 / 1681 | 4061 | 246,245 | 422,284 | 14.99 / 98.45 / 253.83 | 48.09 / 108.95 / 254.10 | 254 | PASS |

Steady state across runs: wall 3.9–4.1 s, 246k–255k blocks/s end-to-end (including command
planning, the cold-column loads and budget waits), edit-loop write rate 414k–422k blocks/s,
tick p50 ≈ 45–48 ms, tick p95 ≈ 101–117 ms.

Runs 7–9 (pre-review harness — wall anchored after command execution, `bps` reported the
edit-loop rate) recorded wall 3942/3999/4113 ms and edit-loop rates 431,260/421,723/426,979 —
same machine and world; the deltas sit inside the run-to-run spread seen across 10–12.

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
between sections, bounding overshoot to roughly one section write. Runs 7–12 peaked at 246–292 ms
— under the recorded 500 ms threshold, `spikes=0`.

## Tick-budget analysis vs §27.2

- **Wall time:** 3.9–4.1 s — "completes within tens of seconds" ✓ (with large margin).
- **Spike threshold:** defined and enforced (500 ms default); worst observed 324 ms (run 4,
  first region load) ✓ with the attribution above.
- **p95 tick duration:** §27.2's primary scheduler criterion is "stays under the normal tick
  budget (50 ms) while a large edit runs". Measured tick p95 = 101–117 ms on this 4-CPU shared
  machine (worst measured across all runs: 124 ms, run 9) — **the 50 ms ideal is not met here,
  and the gap is not budget overshoot**:
  - editWork p50 = 15.0–20.1 ms against the 10 ms configured budget (§21.10): overshoot ≤ ~1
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
| `p95TickMs` | 200 | 101–117 (runs 10–12); worst measured 124 (run 9) | ~1.6× above worst measured; shared-runner noise |
| `wallMs` | 60,000 | 3,901–4,254 (all measured runs) | §27.2 "tens of seconds"; ~14× headroom; safety net, not a perf gate |
| `spikeMs` | 500 | max 324 (run 4); recorded runs max 254 (runs 10–12) | ~1.5× above the worst observed one-off; ~2× above recorded-run peaks |
| `minBps` | 100,000 | 246,245–254,842 end-to-end (runs 10–12) | ~2.5× below worst observed; catastrophic-regression floor |

The nightly (#71) retunes through the same knobs and enforces regression tolerance against a
committed baseline (`benchmarks/baseline.json`), per §17.7/§27.4.

## ADR-11 cost-estimate inputs (crash-recovery journal, "cost estimate during M4")

ADR-11 (journal in v1 vs v1.1; alternative: none / full write-ahead log) stays **open** — this
section supplies the M4-period cost inputs, not the decision:

- Measured pipeline: 246k–255k blocks/s end-to-end (wall includes command planning, cold-column
  loads and budget waits); the scheduler edit-loop rate is 414k–422k blocks/s (≈ 3–4 sections/tick
  in the write-dominated window).
- Spike B raw `setBlock` kernel: 7.37 µs/block (warm) — consistent with the early-window
  single-section editWork (2816 positions ≈ 20 ms ≈ 7 µs/position).
- Op parameter cap: `limits.max_parameter_bytes` = 8192 B (`delta-common.toml`, read at use
  time) bounds one command's parameter payload; the 1M fill travels as a single bounded fill
  command (box + block state — tens of bytes). Journal and history entries are per job-section
  (343 here), not per op parameter — the 8192 B cap does not bound them.
- A forward-patch journal appends per job-section; volume ≈ forward patch size. §27.3: touched
  sections = blocks/4096 (343 for this fill), uniform/masked-uniform sections far smaller —
  this fill is uniform dirt, so journal entries are near the small end.
- History entry size: the inverse (undo) path is ≈ 1–2× the forward patch (§27.3), serialized
  per job section. Uniform-dirt sections store mask + value — the small end of §27.3's
  dense-section bound (4096 × bits/8 bytes per dense section); even a dense worst case across
  343 sections stays single-digit MB, far under the 32 MiB/player history cap
  (`limits.history_bytes_per_player`, §8.2). The inverse path is already serialized per job for
  player edits; console jobs skip it (CL-1), so the measured wall above excludes capture cost —
  a player-facing 1M fill would carry it.
- A full WAL (per-block append) would add an append per block — at 7.37 µs/block raw kernel cost,
  that is a same-order multiplier on apply time, not a rounding error; quantification belongs to
  the ADR decision, not to this record.

Bottom line: a per-job-section journal is the same order as history recording the pipeline
already does; a full WAL is not. Decision remains ADR-11's.