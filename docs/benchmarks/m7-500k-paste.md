# M7 benchmark record — 500k-block clipboard paste on a dedicated server

Scenario: §12 :833 M7 exit criterion — "a 500,000-position paste completes within the
tick budget with no unbounded spike" — and the §17.5/§17.7 measurement methodology
(hardware recorded, fresh world, thresholds set after measurement). This document IS the
exit-criterion proof for milestone M7 (#135).

Harness: `server/src/main/java/com/aomarai/delta/server/dev/BenchmarkHarness.java`
(paste leg, #135), driven by `DELTA_DEV_BENCH=1 ./gradlew :adapter:runServer --no-daemon`.
NOT production code. The same run also carries the M4 1M-fill lane (`BENCH OK`);
this record covers the paste leg only (`BENCH PASTE OK/FAIL`).

## Environment (all runs)

| Item | Value |
|---|---|
| Date | 2026-12-15 |
| CPU | Intel Core Ultra 5 235 — 4 cores, 4 threads (shared machine, `nproc`=4) |
| RAM | 5403 MB total; JVM max heap 1352 MB (run default, no `-Xmx` override) |
| JVM | OpenJDK 21.0.13.1 (Ubuntu build 21.0.13.1+2-1-26.04.1), x86_64 |
| OS | Linux 7.0.0-48-generic |
| World seed | 123456 (`level-seed` in `adapter/run/server/server.properties`; vanilla preserves it) |
| Server | NeoForge 21.11.48 dedicated dev server, fresh world per run, `--no-daemon` |
| Run dir storage | `adapter/run/server` symlinked to tmpfs (`/tmp/delta-run-server`; fsync p50 0.09 ms) for this recording. The repo volume (`/mnt/ai`, virtio `vdb1`) measured **fsync p50 41.65 ms / p90 63.96 ms** on 2026-12-15; vanilla chunk-save joins (`ChunkMap.save` → future join on the main thread) then stalled ticks 0.5–5.8 s per run — a storage artifact outside the edit path (GC-delta 0, editWork p50 unchanged, `mismatches=0`). The fill leg's numbers on tmpfs (wall 3976–4044 ms, spikes=0) match the M4 record made directly on the volume (3924–4061 ms, spikes=0), confirming comparability. On hosts with a fast volume the symlink is unnecessary; CI nightly runners use their own ephemeral disk. |

## Scenario

- **Source box:** x 200..299, y −59..−10, z 200..299 = exactly **500,000 positions**
  (100×50×100; 400 chunk columns of 10×10… 16 sections deep), laid as dirt via the raw
  `setBlock` kernel before the measured window.
- **Block entities:** chests scattered through the source every 7 in x/z, every 3 in y —
  14×14×16 = **3,136 chest block entities** (content-bearing; the paste leg measures
  descriptor round-trip + BE placement, NOT BE payload capture — #137 scope, §20.7 has
  no BE blobs).
- **Copy:** `edit copy 200 -59 200 299 -10 299` from a console-shaped capture source
  (§19.5). Source columns are preloaded first (copy is synchronous; an absent chunk is
  `E_UNLOADED`, §20.6) — the copy itself is setup, outside the measured window.
- **Paste:** `edit paste 400 -59 400` — the destination box is the same shape offset
  +200 on x/z, and is verified **cold** at dispatch (the harness fails loudly otherwise:
  `BENCH paste columns; total=… cold=…`). The measured window therefore exercises the
  real end-to-end path: patch decode, policy validation, cold-column park/load (§21.13),
  budgeted writes and BE placement.
- **Dispatch:** console → no history capture (CL-1): the measurement is apply
  throughput, not capture memory. The clipboard store holds one 500k-cell patch
  (server-side, per-actor cap applies).
- **Measurement window:** starts after setup with a clean `TickMetrics`, empty gap list
  and re-baselined tick clock (same semantics as the M4 record: wall anchors BEFORE
  command execution — parse and plan count toward wall and end-to-end throughput).

### Repro

```sh
cd delta
rm -rf adapter/run/server/world        # fresh world
# hosts whose repo volume has high fsync latency (probe: p50 > 10 ms) should
# symlink the run dir to tmpfs first — see the Environment table:
#   mv adapter/run/server /tmp/delta-run-server
#   ln -s /tmp/delta-run-server adapter/run/server
# first run on a fresh clone: add level-seed=123456 AND max-tick-time=-1 to
# adapter/run/server/server.properties (the vanilla watchdog kills headless
# dev runs on a single >60s tick — cold-world chunk I/O on shared machines;
# the nightly seed step writes both).
DELTA_DEV_BENCH=1 ./gradlew :adapter:runServer --no-daemon
# proof lines on the server console and in adapter/run/server/logs/latest.log:
#   BENCH OK …  /  BENCH FAIL reason=… …            (M4 fill leg, unchanged)
#   BENCH paste columns; total=… cold=…             (destination cold check)
#   BENCH PASTE OK …  /  BENCH PASTE FAIL reason=… …
```

## Methodology notes

- **Warm-up:** 25–27 ticks / 1.45–1.56 s wall before the measured window (JIT + class
  warm; excluded), semantics carried unchanged from the M4 record.
- **Source columns preloaded in-burst:** the copy is synchronous capture; an absent chunk is
  `E_UNLOADED` and the clipboard refuses rather than reading vacuous air (#135 semantics).
  Preload happens inside the same tick burst as the copy dispatch — the copy itself is
  setup, outside the measured window.
- **Cold destination enforced:** 49/49 destination columns cold at paste dispatch (harness
  fails loudly otherwise). The measured window therefore exercises the real end-to-end
  path: patch decode, policy validation, cold-column park/load (§21.13/#69 — the job
  parks on column loads with zero budget consumed), budgeted writes, BE placement.
- **Wall anchor:** BEFORE command execution — parse and plan count toward wall and
  end-to-end bps (same semantics as M4 runs 10–12).
- **Spikes:** tick gaps over `spikeMs` (500), GC-delta sampled per spike; observed
  gcDelta ≈ 0 on every spike — the max gaps (312–333 ms) are first-cold-column
  region loads + chunk registration, consistent with the M4 spike attribution
  (runs 1–6 investigation: one-off early-window vanilla chunk-system processing).
- **No history:** console dispatch → CL-1 — the measured wall excludes capture memory
  cost; a player-facing paste would carry the inverse patch.
- **BE payloads:** chest cells verify placement + BE identity at the destination;
  contents are NOT captured (§20.7 carries block descriptors only; #137 scope).

## Recorded numbers (runs 1–3, final harness, 2026-12-15)

All three runs: 500,000 positions verified read back, `mismatches=0`, `chestBes=3136`,
49/49 destination columns cold at dispatch, `spikes=0`, job completed.

| Run | Warm-up ticks/wall | Paste wall ms | Paste bps | Tick p50/p95/max ms | Max tick gap ms | Spikes | Verdict |
|---|---|---|---|---|---|---|---|
| 1 | 27 / 1557 | 3875 | 129,032 | 40.86 / 120.67 / 312.33 | 312 | 0 | PASS |
| 2 | 25 / 1450 | 3782 | 132,205 | 46.44 / 142.24 / 330.76 | 330 | 0 | PASS |
| 3 | 26 / 1515 | 4010 | 124,688 | 43.79 / 112.44 / 333.01 | 332 | 0 | PASS |

Steady state across runs: paste wall 3.8–4.0 s, 125k–132k blocks/s end-to-end (including
command planning, the cold-column loads and budget waits), tick p50 ≈ 41–46 ms,
tick p95 ≈ 112–142 ms.

Fill-leg context (same runs, M4 lane): wall 3976–4044 ms, end-to-end 247k–252k blocks/s,
edit-loop 414k–432k blocks/s — inside the M4 record's ranges (3924–4061 ms; 414k–422k
edit-loop, with pre-review runs 7–9 reaching 431,260), `spikes=0`. The paste wall is
~equal to the fill wall at half the block count because the paste lane additionally
carries 3,136 chest BE placements and the copy→store→decode path.

## Thresholds (set from the recorded runs, §31.17)

Knob defaults in `BenchmarkHarness` (system property / env fallback: `delta.bench.p95TickMs` /
`DELTA_DEV_BENCH_P95_TICK_MS`, etc.) — the paste leg REUSES the M4 knobs (same run, same
window semantics; origins in m4-1m-fill.md and below).

| Knob | Default | Observed range | Rationale |
|---|---|---|---|
| `p95TickMs` | 200 | 112–142 ms across 3 runs (worst 142.24) | unchanged from M4 record (M4 observed 101–117, worst 124 across all runs); ~40% headroom over the paste-leg worst |
| `wallMs` | 60,000 | 3.8–4.0 s | §12 :833 "completes within the tick budget" — >15× headroom; safety net against pathologies, not a target |
| `spikeMs` | 500 | max gap 312–333 ms, `spikes=0` | unchanged from M4 record; worst gaps are first-cold-column loads (M4 attribution), well under the limit |
| `minBps` | 100,000 | 125k–132k blocks/s | catastrophic-regression floor at ~75–80% of the observed worst run — catches a half-rate-or-worse regression without pinning run-to-run noise |

The nightly (#71) records the paste verdict and figures per run (`pasteVerdict=`,
`pasteWallMs=`, `pasteBps=`, `pasteTickP95Ms=`, `pasteSpikes=` in results.txt; medians in
`benchmark-summary.json` under `pasteLeg`) — **record-only until the baseline is seeded**
with paste figures through a reviewed PR (§27.4); the fill leg keeps its strict
tolerance semantics unchanged.

## Scope notes

- **BE payloads:** chest CONTENT is not captured by the clipboard (§20.7 :1783-1786
  carries block descriptors only); #137 (schematic adapters + persistence) owns it. The
  paste leg verifies chest placement and BE identity at the destination, not contents.
- **Clipboard caps:** the 500k-cell patch is far under `clipboard_bytes_per_player`
  (32 MiB) — a dense 500k dirt patch serializes to a few hundred KB (uniform-section
  encoding, §27.3); chest cells add descriptor refs.
- **No history:** console dispatch captures no history (CL-1), so the measured wall
  excludes capture cost — a player-facing paste would carry the inverse patch.