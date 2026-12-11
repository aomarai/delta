package com.aomarai.delta.server;

import com.aomarai.delta.DeltaConfig;
import com.aomarai.delta.DeltaMod;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.LongSupplier;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Drives running {@link OpJob}s across server ticks under a shared time
 * budget (#47): a huge paste (tens of millions of blocks) is applied in
 * bounded slices per tick instead of one freezing tick, so the server stays
 * responsive while progress and completion stream to the client as the job
 * advances (§4.1, §4.3, §21.11).
 *
 * <p>Jobs advance FIFO by submission order — insertion-ordered iteration,
 * no unordered parallelism (§hard rule: determinism). Each tick shares one
 * budget; the first job consumes it, later jobs yield and resume next tick.
 *
 * <p>Server thread only: {@link ServerTickEvent.Post} fires on the main
 * thread and all job state is touched from there (§AGENTS.md). Self-registers
 * via {@code @EventBusSubscriber} — the {@code :server} pattern proven by
 * {@link PayloadRegistration} and {@code DevHarnesses} (the sibling-module
 * class dirs are merged into the delta virtual jar so the scan fires; see
 * {@code adapter/build.gradle} #43).
 */
@EventBusSubscriber(modid = DeltaMod.MODID)
public final class OpScheduler {

    /**
     * Per-tick apply budget shared by all active jobs. Provenance: §26.1
     * {@code scheduler.base_budget_ms} (#68 — the config seam this note
     * once promised "with #47" lands here), read at use time (per tick)
     * like the admission limits. The 10 ms default keeps the bulk of a
     * 50 ms tick for game logic while still pasting thousands of blocks
     * per tick, so a 50M-block job progresses over minutes rather than
     * freezing the server. The §21.10 adaptive clamp is deferred until
     * the M4 benchmark numbers exist (CL-7).
     */
    private static final LongSupplier BUDGET_NANOS =
            () -> DeltaConfig.BASE_BUDGET_MS.getAsInt() * 1_000_000L;

    /**
     * Minimum gap between progress replies for a single job — bounds chat
     * and network volume for long pastes (§22.7 feedback). Final counts are
     * always sent on completion regardless of this throttle.
     */
    static final long PROGRESS_INTERVAL_NANOS = 2_000_000_000L;

    /** Active jobs, FIFO by submission; server-thread only. */
    private static final List<OpJob> ACTIVE_JOBS = new ArrayList<>();

    private OpScheduler() {}

    /** Queues a job for the next tick(s). The job owns its release. */
    static void submit(OpJob job) {
        ACTIVE_JOBS.add(job);
    }

    /**
     * Number of jobs currently queued or running — the backpressure seam
     * (#47), public for the cross-package dev harnesses.
     */
    public static int activeCount() {
        return ACTIVE_JOBS.size();
    }

    /**
     * Total positions written across the active jobs — the §26.4
     * throughput sample (#68). O(active jobs), server thread only.
     */
    static long blocksDoneTotal() {
        long total = 0L;
        for (OpJob job : ACTIVE_JOBS) {
            total += job.blocksDone;
        }
        return total;
    }

    /**
     * Start time (nanoTime basis) of the oldest active job, 0 when none —
     * the §26.4 oldest-job-age sample (#68). Server thread only.
     */
    static long oldestJobStartNanos() {
        long oldest = 0L;
        for (OpJob job : ACTIVE_JOBS) {
            if (oldest == 0L || job.startNanos < oldest) {
                oldest = job.startNanos;
            }
        }
        return oldest;
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        long tickStartNanos = System.nanoTime();
        boolean hadEditWork = !ACTIVE_JOBS.isEmpty();
        long editNanos = 0L;
        long blocksDelta = 0L;
        if (hadEditWork) {
            long deadline = tickStartNanos + BUDGET_NANOS.getAsLong();
            long blocksBefore = blocksDoneTotal();
            long completedBlocks = 0L;
            Iterator<OpJob> it = ACTIVE_JOBS.iterator();
            while (it.hasNext()) {
                OpJob job = it.next();
                if (job.advance(deadline)) {
                    // Completed jobs leave the queue here: bank their
                    // written positions before the removal loses them.
                    completedBlocks += job.blocksDone;
                    it.remove();
                }
                if (System.nanoTime() >= deadline) {
                    // Budget spent: remaining jobs resume next tick.
                    break;
                }
            }
            editNanos = System.nanoTime() - tickStartNanos;
            blocksDelta = blocksDoneTotal() - blocksBefore + completedBlocks;
        }
        // §26.4 sampling (#68): recordTick measures the tick-cycle gap
        // against the previous call — the first tick of a session records
        // counters only.
        TickMetrics.INSTANCE.recordTick(hadEditWork, editNanos, blocksDelta);
    }

    /**
     * World-lifetime scoping (#60): history and in-flight jobs are
     * per-world session state — an integrated server can open another
     * world in-process under the same player UUIDs (§8.2). Jobs that
     * survived into the next session would record old-world captures
     * under the same UUIDs, so they are dropped here — no terminal reply
     * (the session ended; the log line is the audit record, §25.3) with
     * their job slots released, and the tick-metrics windows reset with
     * them (#68). A dedicated server runs one world per process, so
     * these steps are no-ops there. Server thread only, like the tick
     * handler above.
     */
    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        for (OpJob job : ACTIVE_JOBS) {
            job.dropAtServerStop();
        }
        ACTIVE_JOBS.clear();
        HistoryStore.INSTANCE.clear();
        TickMetrics.INSTANCE.clear();
    }
}
