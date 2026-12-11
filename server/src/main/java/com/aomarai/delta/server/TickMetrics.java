package com.aomarai.delta.server;

import com.aomarai.delta.core.ErrorCode;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * §26.4 tick-metrics collector, milestone-scoped for M4 (#68): the
 * observability seam the 1M-block benchmark harness reads for the §12 exit
 * criterion ("1M-block edit keeps p95 tick time under target; numbers
 * recorded"), and that a future metrics command will expose (command
 * exposure, allocation rate and chunk-load counters are deferred — CL-7).
 *
 * <p>Sampled from {@link OpScheduler#onTick} on the server thread only
 * (hard rule, §AGENTS.md): no locks and no cross-thread visibility claims
 * — a reader on the server thread sees the latest recorded state.
 *
 * <ul>
 *   <li><b>Tick duration, with and without edit work:</b> the gap between
 *       consecutive scheduler-handler firings — the full observed tick
 *       cycle from inside the tick loop (Spike B precedent: tick-gap
 *       histogram from {@code ServerTickEvent.Post}). Classified by
 *       whether a job was active when the handler was entered. The first
 *       tick of a session has no gap to measure and records counters only.
 *   <li><b>Milliseconds per tick spent on editing:</b> time inside the
 *       budgeted job loop, p50/p95 over a bounded window; the max is
 *       all-time since the last clear (#72 review).
 *   <li><b>Blocks per second (overall):</b> total positions written over
 *       total edit time. Per-job throughput already rides the completion
 *       payload (blocksDone + durationMs, §20.4).
 *   <li><b>Queue depth and oldest job age:</b> read live from
 *       {@link OpScheduler}, not sampled into a window.
 *   <li><b>Rejections by code:</b> counted at every typed-rejection funnel
 *       ({@link OpPipeline#reject} post-acceptance; {@code OpRequestHandler}
 *       admission; {@code EditCommands.feedback} on the command channel —
 *       #72 review).
 * </ul>
 *
 * <p>Percentiles are nearest-rank over a bounded window of the most recent
 * samples ({@code capacity}; the oldest is evicted on overflow); an empty
 * window reads 0. The maxima are all-time since the last clear — window
 * eviction must not hide the worst observed tick (#72 review). The clock
 * is an injected supplier so unit tests run
 * without a registry or config bootstrap — the HistoryStore /
 * RequestRateLimiter seam pattern; the production instance reads
 * {@code System.nanoTime}.
 */
public final class TickMetrics {

    /** Default bounded window: ~3.4 minutes of ticks at 20 tps. */
    static final int DEFAULT_WINDOW_CAPACITY = 4096;

    /** Production collector; public for the cross-package dev harnesses (#70). */
    public static final TickMetrics INSTANCE =
            new TickMetrics(DEFAULT_WINDOW_CAPACITY, System::nanoTime);

    private final Window tickWithEditWindow;
    private final Window tickIdleWindow;
    private final Window editWorkWindow;
    private final Map<ErrorCode, Long> rejections = new EnumMap<>(ErrorCode.class);
    private final LongSupplier nanoTime;

    private long lastExitNanos = Long.MIN_VALUE;
    private long totalEditNanos;
    private long totalBlocksApplied;
    private long ticksWithEditWork;
    private long ticksIdle;
    // All-time maxima (#72 review): the bounded windows evict the oldest
    // samples, but "worst tick / worst edit slice since the last clear"
    // must survive eviction — spike detection reads these, not windows.
    private long tickWithEditMaxNanos;
    private long tickIdleMaxNanos;
    private long editWorkMaxNanos;

    TickMetrics(int capacity, LongSupplier nanoTime) {
        this.tickWithEditWindow = new Window(capacity);
        this.tickIdleWindow = new Window(capacity);
        this.editWorkWindow = new Window(capacity);
        this.nanoTime = nanoTime;
    }

    // --- recording (server thread only) ---

    /**
     * One scheduler-tick observation. {@code editNanos} is the time spent
     * in the budgeted loop this tick (0 when no job was active);
     * {@code blocksApplied} is the positions written this tick, including
     * jobs that completed and left the queue. The duration sample is the
     * gap since the previous call.
     */
    void recordTick(boolean hadEditWork, long editNanos, long blocksApplied) {
        long now = nanoTime.getAsLong();
        if (lastExitNanos != Long.MIN_VALUE) {
            long durationNanos = now - lastExitNanos;
            if (hadEditWork) {
                tickWithEditWindow.add(durationNanos);
                if (durationNanos > tickWithEditMaxNanos) {
                    tickWithEditMaxNanos = durationNanos;
                }
            } else {
                tickIdleWindow.add(durationNanos);
                if (durationNanos > tickIdleMaxNanos) {
                    tickIdleMaxNanos = durationNanos;
                }
            }
        }
        lastExitNanos = now;
        if (hadEditWork) {
            ticksWithEditWork++;
            editWorkWindow.add(editNanos);
            if (editNanos > editWorkMaxNanos) {
                editWorkMaxNanos = editNanos;
            }
            totalEditNanos += editNanos;
            totalBlocksApplied += blocksApplied;
        } else {
            ticksIdle++;
        }
    }

    /** One typed rejection (§22.6) — both funnels count here. */
    void recordRejection(ErrorCode code) {
        rejections.merge(code, 1L, Long::sum);
    }

    /**
     * World-lifetime scope (#60, CL-3): metrics reset with history.
     * Public seam (#70): the benchmark harness resets at dispatch so the
     * windows hold job-only samples.
     */
    public void clear() {
        lastExitNanos = Long.MIN_VALUE;
        tickWithEditWindow.clear();
        tickIdleWindow.clear();
        editWorkWindow.clear();
        rejections.clear();
        totalEditNanos = 0L;
        totalBlocksApplied = 0L;
        ticksWithEditWork = 0L;
        ticksIdle = 0L;
        tickWithEditMaxNanos = 0L;
        tickIdleMaxNanos = 0L;
        editWorkMaxNanos = 0L;
    }

    // --- read accessors (public for the cross-package dev harnesses, #70) ---

    /** Observed tick-cycle p50 (ms) on ticks that carried edit work (§26.4). */
    public double tickWithEditP50Ms() {
        return tickWithEditWindow.percentileMs(50);
    }

    /** Observed tick-cycle p95 (ms) on ticks that carried edit work (§26.4). */
    public double tickWithEditP95Ms() {
        return tickWithEditWindow.percentileMs(95);
    }

    /**
     * Worst tick cycle (ms) on ticks that carried edit work since the last
     * clear — all-time: the window evicts old samples, the maximum does
     * not (#72 review).
     */
    public double tickWithEditMaxMs() {
        return tickWithEditMaxNanos / 1_000_000.0;
    }

    /** Observed tick-cycle p50 (ms) on idle ticks (§26.4 baseline). */
    public double tickIdleP50Ms() {
        return tickIdleWindow.percentileMs(50);
    }

    /** Observed tick-cycle p95 (ms) on idle ticks (§26.4 baseline). */
    public double tickIdleP95Ms() {
        return tickIdleWindow.percentileMs(95);
    }

    /** Worst tick cycle (ms) on idle ticks since the last clear — all-time
     *  (#72 review): survives window eviction like the other maxima. */
    public double tickIdleMaxMs() {
        return tickIdleMaxNanos / 1_000_000.0;
    }

    /** Per-tick edit-work p50 (ms) (§26.4). */
    public double editWorkP50Ms() {
        return editWorkWindow.percentileMs(50);
    }

    /** Per-tick edit-work p95 (ms) (§26.4). */
    public double editWorkP95Ms() {
        return editWorkWindow.percentileMs(95);
    }

    /**
     * Worst per-tick edit-work slice (ms) since the last clear — all-time
     * (#72 review): the bounded window evicts old samples, this maximum
     * does not.
     */
    public double editWorkMaxMs() {
        return editWorkMaxNanos / 1_000_000.0;
    }

    /** Total positions written since the last clear (§26.4 numerator). */
    public long totalBlocksApplied() {
        return totalBlocksApplied;
    }

    /**
     * Overall throughput (§26.4 "blocks applied per second ... overall"):
     * total positions written per second of edit work; 0 with no edit time
     * recorded. Per-job throughput rides the completion payload.
     */
    public double blocksPerSecond() {
        return totalEditNanos == 0L ? 0.0
                : totalBlocksApplied * 1_000_000_000.0 / totalEditNanos;
    }

    /** Ticks recorded with edit work since the last clear. */
    public long ticksWithEditWork() {
        return ticksWithEditWork;
    }

    /** Ticks recorded without edit work since the last clear. */
    public long ticksIdle() {
        return ticksIdle;
    }

    /** Jobs queued or running right now (§26.4 queue depth). */
    public int queueDepth() {
        return OpScheduler.activeCount();
    }

    /** Age (ms) of the oldest active job; 0 when the queue is empty. */
    public double oldestJobAgeMs() {
        long oldest = OpScheduler.oldestJobStartNanos();
        // MIN_VALUE is the empty-queue sentinel — 0 is a valid nanoTime
        // value and must not double as one (#72 review).
        return oldest == Long.MIN_VALUE ? 0.0
                : (nanoTime.getAsLong() - oldest) / 1_000_000.0;
    }

    /** Rejections counted for {@code code} since the last clear (§26.4). */
    public long rejections(ErrorCode code) {
        return rejections.getOrDefault(code, 0L);
    }

    /** Bounded sample window: nearest-rank percentiles over the newest samples. */
    private static final class Window {

        private final long[] samples;
        private int count;
        private int head;

        Window(int capacity) {
            this.samples = new long[capacity];
        }

        void add(long valueNanos) {
            samples[head] = valueNanos;
            head = (head + 1) % samples.length;
            if (count < samples.length) {
                count++;
            }
        }

        void clear() {
            count = 0;
            head = 0;
        }

        /** Nearest-rank percentile: rank = ceil(pct/100 × count), clamped to [1, count]. */
        double percentileMs(int pct) {
            if (count == 0) {
                return 0.0;
            }
            long[] sorted = sorted();
            int rank = (int) Math.ceil(pct / 100.0 * count);
            if (rank < 1) {
                rank = 1;
            } else if (rank > count) {
                rank = count;
            }
            return sorted[rank - 1] / 1_000_000.0;
        }

        private long[] sorted() {
            long[] sorted = new long[count];
            // The oldest sample sits at `head` once the ring is full.
            int start = count < samples.length ? 0 : head;
            for (int i = 0; i < count; i++) {
                sorted[i] = samples[(start + i) % samples.length];
            }
            Arrays.sort(sorted);
            return sorted;
        }
    }
}
