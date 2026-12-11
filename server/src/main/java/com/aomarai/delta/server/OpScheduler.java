package com.aomarai.delta.server;

import com.aomarai.delta.DeltaMod;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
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
     * {@code scheduler.base_budget_ms} (the config seam lands with #47);
     * 10 ms keeps the bulk of a 50 ms tick for game logic while still
     * pasting thousands of blocks per tick, so a 50M-block job progresses
     * over minutes rather than freezing the server.
     */
    static final long BUDGET_NANOS = 10_000_000L;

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

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        if (ACTIVE_JOBS.isEmpty()) {
            return;
        }
        long deadline = System.nanoTime() + BUDGET_NANOS;
        Iterator<OpJob> it = ACTIVE_JOBS.iterator();
        while (it.hasNext()) {
            if (it.next().advance(deadline)) {
                it.remove();
            }
            if (System.nanoTime() >= deadline) {
                // Budget spent: remaining jobs resume next tick.
                break;
            }
        }
    }

    /**
     * World-lifetime scoping (#60): history and in-flight jobs are
     * per-world session state — an integrated server can open another
     * world in-process under the same player UUIDs (§8.2). Jobs that
     * survived into the next session would record old-world captures
     * under the same UUIDs, so they are dropped here — no terminal reply
     * (the session ended; the log line is the audit record, §25.3) with
     * their job slots released. A dedicated server runs one world per
     * process, so both steps are no-ops there. Server thread only, like
     * the tick handler above.
     */
    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        for (OpJob job : ACTIVE_JOBS) {
            job.dropAtServerStop();
        }
        ACTIVE_JOBS.clear();
        HistoryStore.INSTANCE.clear();
    }
}
