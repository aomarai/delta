package com.aomarai.delta.server.dev;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.server.OpScheduler;
import com.aomarai.delta.server.TickMetrics;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/**
 * M4 benchmark harness (§27.2, §31.9, §17.5): runs a 1,000,000-block fill
 * through the production pipeline — real command path, plan, budgeted
 * scheduler, chunk parking (#69), fix-up flush — and measures what the
 * design targets ask for: p50/p95/max per-tick edit milliseconds and full
 * tick duration, completion wall time, blocks per second, and the spike
 * count over a defined threshold.
 *
 * <p>This harness IS the §31.9 spike re-run "again in M4 with the real
 * pipeline": Spike B measured the raw setBlock kernel; this measures the
 * production pipeline end to end. The numbers are recorded in
 * docs/benchmarks/ with hardware, date, seed, and the thresholds set
 * after the first measurement (§31.17); §31.9 also sends results to the
 * benchmark repository.
 *
 * <p>The box (x,z 0..99, y −59..40) is exactly 1,000,000 positions across
 * 49 chunk columns (7×7). With no player online the whole world is cold
 * at dispatch (verified 2026-12-11: 49/49 columns absent from the chunk
 * cache despite "Preparing spawn area: 100%"), so the measured window
 * covers the real end-to-end fill (§27.2's scenario): the job parks on
 * async column loads (#69, §21.13), the first region read lands as a
 * one-off tick gap (226–324 ms observed, GC-free), and the remainder of
 * the window is budgeted writes. The dispatch uses a console-shaped
 * source — the trusted operator channel (§19.5), and a console job
 * captures no history, keeping the measurement about apply throughput
 * rather than capture memory.
 *
 * <p>A warm-up fill precedes the measured window (JMH methodology): the
 * first measured run (no warm-up) showed a 702 ms first-tick gap — the
 * interpreted write kernel plus the first cold-column load, not steady
 * state. The warm-up (65,536 positions, a disjoint box in the negative
 * quadrant) compiles the kernel, warms the command/plan path and settles
 * GC. Its box is deliberately disjoint from the measured one so the
 * measured window still exercises the park/load path. The measured
 * window starts from clean {@link TickMetrics} and an empty gap list, so
 * the recorded numbers and thresholds (§31.17) describe the running
 * server.
 *
 * <p>The M7 exit criterion (§12: "Large paste works within budget and
 * limits"; §11 scenario "paste a 500k-block schematic with many block
 * entities", #135) extends the same run: after the 1M-fill BENCH line, a
 * 500,000-position source box (x,z 200..299, y −59..−10) of dirt with
 * chests scattered through it (every 7 in x/z, every 3 in y — 3,136
 * block entities) is copied through the server-held clipboard and pasted
 * into a destination box at +200 on x/z. The source columns are
 * preloaded (the synchronous copy reads chunks — an unloaded chunk is a
 * typed {@code E_UNLOADED}, §19.8); the destination columns are
 * verified COLD at dispatch and fail loudly otherwise (the same
 * reproducibility contract as the fill window), so the measured paste
 * window covers the real end-to-end park-and-apply path. The paste is a
 * console job: no history, no capture memory — the measurement stays
 * about apply throughput. The {@code BENCH PASTE OK/FAIL} line carries
 * the same measured figures and limit knobs.
 *
 * <p>Threshold knobs (system properties with env fallback). Defaults set
 * from the recorded runs (docs/benchmarks/m4-1m-fill.md, 2026-12-11)
 * with shared-runner headroom (§17.14). The nightly (#71) can retune
 * through the same knobs and compares results against a committed
 * baseline (§17.7): {@code delta.bench.p95TickMs}, {@code delta.bench.wallMs},
 * {@code delta.bench.spikeMs}, {@code delta.bench.minBps}.
 *
 * <p>Reproducibility: fresh world ({@code rm -rf adapter/run/server/world})
 * with {@code level-seed=123456} in {@code adapter/run/server/server.properties},
 * {@code --no-daemon} (Spike B operational finding F7), hardware logged at
 * startup (§17.7: "with hardware details recorded").
 *
 * <p>Property-gated dev scaffolding (system property {@code delta.dev.bench}
 * or env {@code DELTA_DEV_BENCH}; registered by {@link DevHarnesses});
 * default off, zero production impact. NOT production code. Termination
 * follows {@link EndToEndHarness}'s documented pattern: {@code Runtime.halt}
 * without shutdown hooks (stopServer() hangs the dev server; System.exit
 * deadlocks NeoForge shutdown hooks holding port 25565 and
 * world/session.lock). World persistence: the measured window requires cold
 * columns — run on a fresh world ({@code rm -rf adapter/run/server/world});
 * warm columns fail the run loudly instead of reporting incomparable numbers.
 */
public final class BenchmarkHarness {

    private static final Logger LOGGER = DeltaMod.LOGGER;

    /** Benchmark box, inclusive: 100×100×100 = exactly 1,000,000 positions. */
    private static final int MIN_X = 0;
    private static final int MIN_Y = -59;
    private static final int MIN_Z = 0;
    private static final int MAX_X = 99;
    private static final int MAX_Y = 40;
    private static final int MAX_Z = 99;
    private static final int EXPECTED_BLOCKS = 1_000_000;

    /** Terminal notification key (§22.7) — the same key EndToEndHarness proves. */
    private static final String COMPLETED_KEY = "delta.command.fill.completed";

    private static final String BENCH_FILL_COMMAND =
            "edit fill 0 -59 0 99 40 99 minecraft:dirt";

    /**
     * Warm-up fill (JMH methodology — see {@link #dispatchWarmup}): a
     * 64×16×64 = 65,536-position box in the negative quadrant, disjoint
     * from the measured box.
     */
    private static final String WARMUP_FILL_COMMAND =
            "edit fill -64 -59 -64 -1 -44 -1 minecraft:cobblestone";

    // Thresholds set from the recorded runs (§31.17, L86 origins):
    // runs 10–12, 2026-12-11, on a 4-CPU shared machine (49 cold
    // columns, seed 123456, docs/benchmarks/m4-1m-fill.md):
    // tick p95 101–117 ms, wall 3.9–4.1 s, end-to-end 246k–255k
    // blocks/s; worst spike across all measured runs 324 ms (first
    // region-file load). Limits carry ~1.5–14× headroom for noisy
    // shared CI runners (§17.14).
    private static final double P95_TICK_LIMIT_MS =
            knob("delta.bench.p95TickMs", "DELTA_DEV_BENCH_P95_TICK_MS", 200.0);
    private static final double WALL_LIMIT_MS =
            knob("delta.bench.wallMs", "DELTA_DEV_BENCH_WALL_MS", 60_000.0);
    private static final double SPIKE_LIMIT_MS =
            knob("delta.bench.spikeMs", "DELTA_DEV_BENCH_SPIKE_MS", 500.0);
    private static final double MIN_BPS =
            knob("delta.bench.minBps", "DELTA_DEV_BENCH_MIN_BPS", 100_000.0);

    /** Safety net: 6000 ticks = 5 minutes at 20 TPS, far above the expected wall. */
    private static final int WAIT_TIMEOUT_TICKS = 6000;

    // ——— M7 paste benchmark (§12 exit criterion, #135): source box
    // 100×50×100 = exactly 500,000 positions; destination the same shape
    // offset +200 on x/z. Chests scattered every 7 in x/z, every 3 in y:
    // 14×14×16 = 3,136 block entities inside the source. ———

    private static final int PASTE_SRC_MIN_X = 200;
    private static final int PASTE_SRC_MIN_Y = -59;
    private static final int PASTE_SRC_MIN_Z = 200;
    private static final int PASTE_SRC_MAX_X = 299;
    private static final int PASTE_SRC_MAX_Y = -10;
    private static final int PASTE_SRC_MAX_Z = 299;
    private static final int PASTE_DST_MIN_X = 400;
    private static final int PASTE_DST_MIN_Y = -59;
    private static final int PASTE_DST_MIN_Z = 400;
    private static final int PASTE_DST_MAX_X = 499;
    private static final int PASTE_DST_MAX_Y = -10;
    private static final int PASTE_DST_MAX_Z = 499;
    /** Source→destination offset on x and z. */
    private static final int PASTE_OFFSET = 200;
    private static final int EXPECTED_PASTE_BLOCKS = 500_000;

    /** The clipboard legs of the paste scenario (§19.5 commands). */
    private static final String PASTE_COPY_COMMAND =
            "edit copy 200 -59 200 299 -10 299";
    private static final String PASTE_DISPATCH_COMMAND =
            "edit paste 400 -59 400";
    /** Terminal notification key of the paste leg (§22.7). */
    private static final String PASTE_COMPLETED_KEY = "delta.command.paste.completed";

    /** Terminal phase: halt. */
    private static final int HALT_PHASE = 6;

    private MinecraftServer server;
    private ServerLevel level;
    private int phase; // 0 warmup, 1 warmup drain, 2 fill measured drain,
    // 3 paste setup, 4 paste measured drain, 5 paste report, 6 halt
    private int waitTicks;
    private int warmupTicks;
    private long warmupStartNanos;
    private boolean ok;
    private String failure;
    private CapturingSource benchSource;
    private CapturingSource pasteSource;
    /** Chests scattered through the paste source box (BE presence proof). */
    private int chestCount;
    // Long.MIN_VALUE sentinels: System.nanoTime() has no guaranteed origin —
    // negative values are valid (the #72 review hit the same trap in
    // OpScheduler.oldestJobStartNanos).
    private long dispatchNanos = Long.MIN_VALUE;
    private long lastTickNanos = Long.MIN_VALUE;
    private boolean measuring;
    private final List<Double> tickGapMs = new ArrayList<>();
    private int spikes;
    private long lastGcMs; // cumulative GC collection time at the previous tick

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        server = event.getServer();
        level = server.overworld();
        // §17.7: hardware details recorded with the run.
        LOGGER.info("BENCH harness active; java={} arch={} cpus={} maxHeapMb={} level={}",
                System.getProperty("java.version"), System.getProperty("os.arch"),
                Runtime.getRuntime().availableProcessors(),
                Runtime.getRuntime().maxMemory() / 1_048_576L, level);
    }

    @SubscribeEvent
    public void onTick(ServerTickEvent.Post event) {
        long now = System.nanoTime();
        long gapMs = lastTickNanos != Long.MIN_VALUE ? (now - lastTickNanos) / 1_000_000L : -1L;
        lastTickNanos = now;
        // GC sampling for spike attribution (diagnostic, #70): cumulative
        // collection time across collectors; the per-tick delta rides on
        // the spike log line. Dev harness only — not production code.
        long gcMs = 0L;
        for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            long t = bean.getCollectionTime();
            if (t > 0L) {
                gcMs += t;
            }
        }
        long gcDeltaMs = gcMs - lastGcMs;
        lastGcMs = gcMs;
        switch (phase) {
            case 0 -> dispatchWarmup();
            case 1 -> {
                if (OpScheduler.activeCount() == 0) {
                    LOGGER.info("BENCH warmup complete; ticks={} wallMs={}",
                            warmupTicks, (System.nanoTime() - warmupStartNanos) / 1_000_000L);
                    beginMeasured();
                } else if (++warmupTicks > WAIT_TIMEOUT_TICKS) {
                    ok = false;
                    failure = "warmup job still active after " + warmupTicks + " ticks";
                    report();
                    phase = HALT_PHASE;
                }
            }
            case 2 -> {
                if (measuring && gapMs >= 0L) {
                    // The fill window's gap collection (M4 scenario).
                    // Spike B's tick-gap precedent: the gap between
                    // consecutive Post firings IS the full tick duration.
                    tickGapMs.add((double) gapMs);
                    if (gapMs > (long) SPIKE_LIMIT_MS) {
                        spikes++;
                        // Rare diagnostic (nightly triage, #71): where in
                        // the measured window the spike landed. Not an
                        // inner loop — a spike is at most a handful per run.
                        LOGGER.warn("BENCH spike; measuredTick={} gapMs={} wallMs={} gcDeltaMs={}",
                                tickGapMs.size(), gapMs,
                                (System.nanoTime() - dispatchNanos) / 1_000_000L, gcDeltaMs);
                    }
                }
                if (OpScheduler.activeCount() == 0) {
                    measuring = false;
                    report();
                    phase = ok ? 3 : HALT_PHASE;
                } else if (++waitTicks > WAIT_TIMEOUT_TICKS) {
                    measuring = false;
                    failure = "bench job still active after " + waitTicks + " ticks";
                    ok = false;
                    report();
                    phase = HALT_PHASE;
                }
            }
            case 3 -> {
                // Paste setup is synchronous (fixtures, copy, dispatch);
                // errors fast-forward to halt with the FAIL contract.
                pasteSetup();
            }
            case 4 -> {
                if (measuring && gapMs >= 0L) {
                    // The paste window's gap collection — same spike
                    // precedent and diagnostic as the fill window.
                    tickGapMs.add((double) gapMs);
                    if (gapMs > (long) SPIKE_LIMIT_MS) {
                        spikes++;
                        LOGGER.warn("BENCH paste spike; measuredTick={} gapMs={} wallMs={} "
                                        + "gcDeltaMs={}",
                                tickGapMs.size(), gapMs,
                                (System.nanoTime() - dispatchNanos) / 1_000_000L, gcDeltaMs);
                    }
                }
                if (OpScheduler.activeCount() == 0) {
                    measuring = false;
                    phase = 5;
                } else if (++waitTicks > WAIT_TIMEOUT_TICKS) {
                    measuring = false;
                    ok = false;
                    failure = "bench paste job still active after " + waitTicks + " ticks";
                    reportPaste();
                    phase = HALT_PHASE;
                }
            }
            case 5 -> {
                reportPaste();
                phase = HALT_PHASE;
            }
            default -> {
                // One extra tick so the run's log lines land and the tick
                // completes before halting (EndToEndHarness's documented
                // shutdown-deadlock rationale).
                Runtime.getRuntime().halt(ok ? 0 : 1);
            }
        }
    }

    /**
     * Warm-up fill (JMH methodology): dispatches a small disjoint box
     * before the measured window. It compiles the write kernel (the first
     * measured run showed a 702 ms first-tick gap from the interpreted
     * kernel — cold-JVM startup, not steady state), warms the
     * command/plan path and settles GC, so the measured ticks describe the
     * running server §27.2's targets are about. Unmeasured: gaps are not
     * recorded and {@link TickMetrics} is cleared at the measured
     * dispatch.
     */
    private void dispatchWarmup() {
        warmupStartNanos = System.nanoTime();
        CapturingSource warmupSource = new CapturingSource(server, level, null,
                "DeltaBenchWarmup");
        try {
            server.getCommands().getDispatcher().execute(WARMUP_FILL_COMMAND, warmupSource);
        } catch (CommandSyntaxException e) {
            ok = false;
            failure = "warmup dispatch: " + e.getMessage();
            report();
            phase = 3;
            return;
        }
        phase = 1;
    }

    /** Opens the measured window: clean metric seam, then the 1M fill. */
    private void beginMeasured() {
        TickMetrics.INSTANCE.clear(); // public seam (#70): job-only windows
        // One-shot spike-hunt diagnostic (#70): column temperature at
        // dispatch. Not a per-tick path. Attributes the early-window gap:
        // cold columns mean the job parks on async loads; all-warm means
        // the gap is first-write overhead.
        int totalColumns = 0;
        int coldColumns = 0;
        for (int cx = MIN_X >> 4; cx <= (MAX_X >> 4); cx++) {
            for (int cz = MIN_Z >> 4; cz <= (MAX_Z >> 4); cz++) {
                totalColumns++;
                if (level.getChunkSource().getChunkNow(cx, cz) == null) {
                    coldColumns++;
                }
            }
        }
        LOGGER.info("BENCH columns; total={} cold={}", totalColumns, coldColumns);
        if (coldColumns != totalColumns) {
            // Reproducibility: the documented scenario is a fresh world; warm
            // columns silently skip the park-and-load path the recorded numbers
            // depend on. Fail loudly instead of reporting incomparable figures.
            ok = false;
            failure = "warm columns at dispatch: cold=" + coldColumns + "/" + totalColumns
                    + " - fresh world required (rm -rf adapter/run/server/world)";
            report();
            phase = HALT_PHASE;
            return;
        }
        // Wall starts BEFORE the command executes: synchronous parse, plan
        // construction and queueing are part of command-to-completion time
        // (§27.2 end-to-end honesty).
        measuring = true;
        dispatchNanos = System.nanoTime();
        lastTickNanos = dispatchNanos; // the gap baseline is the dispatch tick
        benchSource = new CapturingSource(server, level, null, "DeltaE2EBench");
        try {
            server.getCommands().getDispatcher().execute(BENCH_FILL_COMMAND, benchSource);
        } catch (CommandSyntaxException e) {
            measuring = false;
            ok = false;
            failure = "bench dispatch: " + e.getMessage();
            report();
            phase = HALT_PHASE;
            return;
        }
        phase = 2;
    }

    /**
     * Paste scenario setup (phase 3, §12 M7 exit criterion): lay the
     * 500,000-position source box (dirt + scattered chests), copy it
     * through the server-held clipboard (synchronous — the capture reads
     * chunks, so the source columns are preloaded first), verify the
     * destination columns are COLD (the fill window's reproducibility
     * contract), open a clean measurement window and dispatch the paste.
     * Every error path reports and halts — the run never continues into
     * incomparable numbers.
     */
    private void pasteSetup() {
        for (int cx = PASTE_SRC_MIN_X >> 4; cx <= (PASTE_SRC_MAX_X >> 4); cx++) {
            for (int cz = PASTE_SRC_MIN_Z >> 4; cz <= (PASTE_SRC_MAX_Z >> 4); cz++) {
                level.getChunk(cx, cz);
            }
        }
        for (int x = PASTE_SRC_MIN_X; x <= PASTE_SRC_MAX_X; x++) {
            for (int y = PASTE_SRC_MIN_Y; y <= PASTE_SRC_MAX_Y; y++) {
                for (int z = PASTE_SRC_MIN_Z; z <= PASTE_SRC_MAX_Z; z++) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.DIRT.defaultBlockState(), 0);
                }
            }
        }
        chestCount = 0;
        for (int x = PASTE_SRC_MIN_X; x <= PASTE_SRC_MAX_X - 5; x += 7) {
            for (int y = PASTE_SRC_MIN_Y; y <= PASTE_SRC_MAX_Y - 2; y += 3) {
                for (int z = PASTE_SRC_MIN_Z; z <= PASTE_SRC_MAX_Z - 5; z += 7) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.CHEST.defaultBlockState(), 0);
                    chestCount++;
                }
            }
        }
        pasteSource = new CapturingSource(server, level, null, "DeltaBenchPaste");
        int rc;
        try {
            rc = server.getCommands().getDispatcher().execute(PASTE_COPY_COMMAND, pasteSource);
        } catch (CommandSyntaxException e) {
            ok = false;
            failure = "paste copy dispatch: " + e.getMessage();
            reportPaste();
            phase = HALT_PHASE;
            return;
        }
        if (rc != 1) {
            ok = false;
            failure = "paste copy dispatch rc=" + rc + " (expected 1)";
            reportPaste();
            phase = HALT_PHASE;
            return;
        }
        int totalColumns = 0;
        int coldColumns = 0;
        for (int cx = PASTE_DST_MIN_X >> 4; cx <= (PASTE_DST_MAX_X >> 4); cx++) {
            for (int cz = PASTE_DST_MIN_Z >> 4; cz <= (PASTE_DST_MAX_Z >> 4); cz++) {
                totalColumns++;
                if (level.getChunkSource().getChunkNow(cx, cz) == null) {
                    coldColumns++;
                }
            }
        }
        LOGGER.info("BENCH paste columns; total={} cold={}", totalColumns, coldColumns);
        if (coldColumns != totalColumns) {
            ok = false;
            failure = "warm paste destination columns: cold=" + coldColumns + "/"
                    + totalColumns
                    + " - fresh world required (rm -rf adapter/run/server/world)";
            reportPaste();
            phase = HALT_PHASE;
            return;
        }
        // The paste window: clean seams, then the dispatch. Wall starts
        // before the command executes (the fill window's end-to-end
        // honesty, §27.2). The copy/setup work above sits OUTSIDE the
        // window — lastTickNanos re-baselines on the dispatch instant.
        measuring = true;
        dispatchNanos = System.nanoTime();
        lastTickNanos = dispatchNanos;
        tickGapMs.clear();
        spikes = 0;
        TickMetrics.INSTANCE.clear();
        try {
            rc = server.getCommands().getDispatcher().execute(PASTE_DISPATCH_COMMAND,
                    pasteSource);
        } catch (CommandSyntaxException e) {
            measuring = false;
            ok = false;
            failure = "paste dispatch: " + e.getMessage();
            reportPaste();
            phase = HALT_PHASE;
            return;
        }
        if (rc != 1) {
            measuring = false;
            ok = false;
            failure = "paste dispatch rc=" + rc + " (expected 1)";
            reportPaste();
            phase = HALT_PHASE;
            return;
        }
        phase = 4;
    }

    /**
     * The paste leg's report (phase 5, or any error path): verifies every
     * destination position — dirt where the source held dirt, a chest
     * WITH a block entity where the source held a chest — and logs the
     * {@code BENCH PASTE} line with the measured figures, the TickMetrics
     * paste-window seam, the harness-measured tick gaps, and the same
     * knob limits the fill line used. The pass/fail contract mirrors the
     * fill report: wall, tick p95, throughput and spikes.
     */
    private void reportPaste() {
        long wallMs = dispatchNanos != Long.MIN_VALUE
                ? (System.nanoTime() - dispatchNanos) / 1_000_000L : -1L;
        int mismatches = 0;
        BlockPos firstMismatch = null;
        int chestCells = 0;
        int chestBes = 0;
        for (int x = PASTE_DST_MIN_X; x <= PASTE_DST_MAX_X; x++) {
            for (int y = PASTE_DST_MIN_Y; y <= PASTE_DST_MAX_Y; y++) {
                for (int z = PASTE_DST_MIN_Z; z <= PASTE_DST_MAX_Z; z++) {
                    BlockPos dst = new BlockPos(x, y, z);
                    BlockPos src = dst.offset(-PASTE_OFFSET, 0, -PASTE_OFFSET);
                    boolean srcChest = level.getBlockState(src).is(Blocks.CHEST);
                    BlockState state = level.getBlockState(dst);
                    boolean match;
                    if (srcChest) {
                        chestCells++;
                        match = state.is(Blocks.CHEST)
                                && level.getBlockEntity(dst) instanceof ChestBlockEntity;
                        if (match) {
                            chestBes++;
                        }
                    } else {
                        match = state.is(Blocks.DIRT);
                    }
                    if (!match) {
                        mismatches++;
                        if (firstMismatch == null) {
                            firstMismatch = dst;
                        }
                    }
                }
            }
        }
        boolean completed = pasteSource != null && pasteSource.sawKey(PASTE_COMPLETED_KEY);
        double endToEndBps = wallMs > 0L
                ? EXPECTED_PASTE_BLOCKS * 1000.0 / wallMs : 0.0;
        double tickP50 = TickMetrics.INSTANCE.tickWithEditP50Ms();
        double tickP95 = TickMetrics.INSTANCE.tickWithEditP95Ms();
        double tickMax = TickMetrics.INSTANCE.tickWithEditMaxMs();
        double gapP50 = percentile(50.0);
        double gapP95 = percentile(95.0);
        double gapMax = tickGapMs.isEmpty() ? 0.0 : tickGapMs.get(tickGapMs.size() - 1);

        boolean pass = failure == null && mismatches == 0 && completed
                && chestBes == chestCells && chestCells == chestCount
                && wallMs >= 0L && wallMs <= (long) WALL_LIMIT_MS
                && tickP95 <= P95_TICK_LIMIT_MS && endToEndBps >= MIN_BPS && spikes == 0;
        ok = pass;
        if (pass) {
            LOGGER.info("BENCH PASTE OK blocks={} chestBes={} mismatches=0 wallMs={} bps={} "
                            + "tickP50Ms={} tickP95Ms={} tickMaxMs={} "
                            + "gapP50Ms={} gapP95Ms={} gapMaxMs={} spikes={} "
                            + "limits p95TickMs={} wallMs={} spikeMs={} minBps={}",
                    EXPECTED_PASTE_BLOCKS, chestBes, wallMs, fmt(endToEndBps),
                    fmt(tickP50), fmt(tickP95), fmt(tickMax), fmt(gapP50), fmt(gapP95),
                    fmt(gapMax), spikes, fmt(P95_TICK_LIMIT_MS), fmt(WALL_LIMIT_MS),
                    fmt(SPIKE_LIMIT_MS), fmt(MIN_BPS));
        } else {
            if (failure == null) {
                failure = "mismatches=" + mismatches + " completed=" + completed
                        + " chestBes=" + chestBes + "/" + chestCells + " (scattered "
                        + chestCount + ")" + " wallMs=" + wallMs + " p95TickMs="
                        + fmt(tickP95) + " bps=" + fmt(endToEndBps) + " spikes=" + spikes;
            }
            LOGGER.error("BENCH PASTE FAIL reason={} blocks={} mismatches={} "
                            + "firstMismatch={} chestBes={}/{} wallMs={} bps={} "
                            + "tickP50Ms={} tickP95Ms={} tickMaxMs={} gapP50Ms={} "
                            + "gapP95Ms={} gapMaxMs={} spikes={} "
                            + "limits p95TickMs={} wallMs={} spikeMs={} minBps={}",
                    failure, EXPECTED_PASTE_BLOCKS, mismatches, firstMismatch,
                    chestBes, chestCells, wallMs, fmt(endToEndBps), fmt(tickP50),
                    fmt(tickP95), fmt(tickMax), fmt(gapP50), fmt(gapP95), fmt(gapMax),
                    spikes, fmt(P95_TICK_LIMIT_MS), fmt(WALL_LIMIT_MS),
                    fmt(SPIKE_LIMIT_MS), fmt(MIN_BPS));
        }
    }

    /**
     * Verifies every position and logs the BENCH line with the measured
     * numbers, the TickMetrics production seam, the harness-measured tick
     * gaps, and the knob values the pass/fail decision used. Wall time spans
     * dispatch (including synchronous command parse and plan construction) to
     * drain detection — within one tick (50 ms) of the terminal reply, the
     * precision §27.2's "tens of seconds" claim needs, no more. Throughput is
     * end-to-end (blocks over that whole span); TickMetrics' edit-loop rate
     * rides alongside as an informational figure.
     */
    private void report() {
        long wallMs = measuring || dispatchNanos != Long.MIN_VALUE
                ? (System.nanoTime() - dispatchNanos) / 1_000_000L : -1L;
        int mismatches = 0;
        BlockPos firstMismatch = null;
        for (int x = MIN_X; x <= MAX_X; x++) {
            for (int y = MIN_Y; y <= MAX_Y; y++) {
                for (int z = MIN_Z; z <= MAX_Z; z++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (!level.getBlockState(pos).is(Blocks.DIRT)) {
                        mismatches++;
                        if (firstMismatch == null) {
                            firstMismatch = pos;
                        }
                    }
                }
            }
        }
        boolean completed = benchSource != null && benchSource.sawKey(COMPLETED_KEY);
        // End-to-end throughput: blocks over the full measured span —
        // dispatch, scheduler waits, chunk loads and the edit loop.
        // TickMetrics.blocksPerSecond() is the edit-loop rate and rides
        // alongside as an informational figure.
        double endToEndBps = wallMs > 0L ? EXPECTED_BLOCKS * 1000.0 / wallMs : 0.0;
        double editLoopBps = TickMetrics.INSTANCE.blocksPerSecond();
        double editP50 = TickMetrics.INSTANCE.editWorkP50Ms();
        double editP95 = TickMetrics.INSTANCE.editWorkP95Ms();
        double editMax = TickMetrics.INSTANCE.editWorkMaxMs();
        double tickP50 = TickMetrics.INSTANCE.tickWithEditP50Ms();
        double tickP95 = TickMetrics.INSTANCE.tickWithEditP95Ms();
        double tickMax = TickMetrics.INSTANCE.tickWithEditMaxMs();
        double gapP50 = percentile(50.0);
        double gapP95 = percentile(95.0);
        double gapMax = tickGapMs.isEmpty() ? 0.0 : tickGapMs.get(tickGapMs.size() - 1);

        boolean pass = failure == null && mismatches == 0 && completed
                && wallMs >= 0L && wallMs <= (long) WALL_LIMIT_MS
                && tickP95 <= P95_TICK_LIMIT_MS && endToEndBps >= MIN_BPS && spikes == 0;
        ok = pass;
        if (pass) {
            LOGGER.info("BENCH OK blocks={} mismatches=0 wallMs={} bps={} editLoopBps={} "
                            + "editWorkP50Ms={} editWorkP95Ms={} editWorkMaxMs={} "
                            + "tickP50Ms={} tickP95Ms={} tickMaxMs={} "
                            + "gapP50Ms={} gapP95Ms={} gapMaxMs={} spikes={} "
                            + "limits p95TickMs={} wallMs={} spikeMs={} minBps={}",
                    EXPECTED_BLOCKS, wallMs, fmt(endToEndBps), fmt(editLoopBps),
                    fmt(editP50), fmt(editP95), fmt(editMax),
                    fmt(tickP50), fmt(tickP95), fmt(tickMax), fmt(gapP50), fmt(gapP95),
                    fmt(gapMax), spikes, fmt(P95_TICK_LIMIT_MS), fmt(WALL_LIMIT_MS),
                    fmt(SPIKE_LIMIT_MS), fmt(MIN_BPS));
        } else {
            if (failure == null) {
                failure = "mismatches=" + mismatches + " completed=" + completed
                        + " wallMs=" + wallMs + " p95TickMs=" + fmt(tickP95)
                        + " bps=" + fmt(endToEndBps) + " spikes=" + spikes;
            }
            LOGGER.error("BENCH FAIL reason={} blocks={} mismatches={} firstMismatch={} "
                            + "wallMs={} bps={} editLoopBps={} editWorkP50Ms={} editWorkP95Ms={} "
                            + "editWorkMaxMs={} tickP50Ms={} tickP95Ms={} tickMaxMs={} "
                            + "gapP50Ms={} gapP95Ms={} gapMaxMs={} spikes={} "
                            + "limits p95TickMs={} wallMs={} spikeMs={} minBps={}",
                    failure, EXPECTED_BLOCKS, mismatches, firstMismatch, wallMs,
                    fmt(endToEndBps), fmt(editLoopBps),
                    fmt(editP50), fmt(editP95), fmt(editMax), fmt(tickP50), fmt(tickP95),
                    fmt(tickMax), fmt(gapP50), fmt(gapP95), fmt(gapMax), spikes,
                    fmt(P95_TICK_LIMIT_MS), fmt(WALL_LIMIT_MS), fmt(SPIKE_LIMIT_MS),
                    fmt(MIN_BPS));
        }
    }

    /** Nearest-rank percentile over the collected gaps, ascending-sorted. */
    private double percentile(double p) {
        if (tickGapMs.isEmpty()) {
            return 0.0;
        }
        Collections.sort(tickGapMs);
        int idx = (int) Math.ceil(p / 100.0 * tickGapMs.size()) - 1;
        if (idx < 0) {
            idx = 0;
        }
        if (idx >= tickGapMs.size()) {
            idx = tickGapMs.size() - 1;
        }
        return tickGapMs.get(idx);
    }

    private static double knob(String prop, String env, double fallback) {
        String value = System.getProperty(prop, System.getenv(env));
        if (value == null) {
            return fallback;
        }
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            // A malformed knob must not abort mod setup: the harness is
            // dev-only scaffolding, so warn and run on the default instead.
            LOGGER.warn("Delta bench knob {}={} is not numeric; using default {}",
                    prop, value, fallback);
            return fallback;
        }
    }

    private static String fmt(double v) {
        return String.format("%.2f", v);
    }
}
