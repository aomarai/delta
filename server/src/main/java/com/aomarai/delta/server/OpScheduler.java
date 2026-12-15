package com.aomarai.delta.server;

import com.aomarai.delta.DeltaConfig;
import com.aomarai.delta.DeltaMod;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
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
     * Snapshot of the active jobs, FIFO preserved (§19.5 admin queue row,
     * #146): a copied list so the command iterates without holding the
     * internal one. Server thread only (hard rule 3).
     */
    static List<OpJob> activeJobsSnapshot() {
        return List.copyOf(ACTIVE_JOBS);
    }

    /**
     * Requests cancellation of the owner's jobs whose gates no longer pass
     * (§19.4 permission re-validation, #144): queued jobs cancel before
     * their first unit, running jobs after their current one — the flag
     * is consumed inside {@link OpJob#advance}, so the tick loop's
     * ownership rules (slot release, terminal reply) stay the job's own.
     * Returns how many jobs were marked. Server thread only.
     */
    static int cancelJobsOf(UUID owner, Predicate<OpJob> stillAllowed) {
        int cancelled = 0;
        for (OpJob job : ACTIVE_JOBS) {
            if (Objects.equals(job.owner(), owner) && !stillAllowed.test(job)) {
                job.requestCancel();
                cancelled++;
            }
        }
        return cancelled;
    }

    /**
     * Total positions written across the active jobs — the §26.4
     * throughput sample (#68). O(active jobs), server thread only.
     * Indexed scan: no iterator allocation on the per-tick metric path
     * (#72 review, AGENTS.md "no allocation in loops").
     */
    static long blocksDoneTotal() {
        long total = 0L;
        for (int i = 0; i < ACTIVE_JOBS.size(); i++) {
            total += ACTIVE_JOBS.get(i).blocksDone;
        }
        return total;
    }

    /**
     * Start time (nanoTime basis) of the oldest active job,
     * {@link Long#MIN_VALUE} when none — the §26.4 oldest-job-age sample
     * (#68). MIN_VALUE, not 0: nanoTime has no guaranteed origin, so a
     * real start time of 0 is representable and must not collide with the
     * empty sentinel (#72 review). Indexed scan per above. Server thread
     * only.
     */
    static long oldestJobStartNanos() {
        long oldest = Long.MIN_VALUE;
        for (int i = 0; i < ACTIVE_JOBS.size(); i++) {
            OpJob job = ACTIVE_JOBS.get(i);
            if (oldest == Long.MIN_VALUE || job.startNanos < oldest) {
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
            // The budget anchors at the tick start (§21.10); the edit-time
            // metric starts at the loop, excluding the metric setup above
            // (#72 review).
            long deadline = tickStartNanos + BUDGET_NANOS.getAsLong();
            long blocksBefore = blocksDoneTotal();
            long completedBlocks = 0L;
            long loopStartNanos = System.nanoTime();
            // Indexed scan-and-remove: no iterator allocation on the
            // per-tick path (#72 review, AGENTS.md "no allocation in
            // loops"); removal shifts at most max_active_jobs entries.
            for (int i = 0; i < ACTIVE_JOBS.size(); i++) {
                OpJob job = ACTIVE_JOBS.get(i);
                boolean done;
                try {
                    done = job.advance(deadline);
                } catch (RuntimeException e) {
                    // A terminal-tail failure escaped advance (#86 review):
                    // the job's finally already released its tickets and
                    // slot, so it is terminal regardless — drop it instead
                    // of stranding it in the queue for endless retries.
                    DeltaMod.LOGGER.error("Delta op job dropped after escaped "
                            + "failure: requestId={}", job.requestId, e);
                    done = true;
                }
                if (done) {
                    // Completed jobs leave the queue here: bank their
                    // written positions before the removal loses them.
                    completedBlocks += job.blocksDone;
                    ACTIVE_JOBS.remove(i);
                    i--;
                }
                if (System.nanoTime() >= deadline) {
                    // Budget spent: remaining jobs resume next tick.
                    break;
                }
            }
            editNanos = System.nanoTime() - loopStartNanos;
            blocksDelta = blocksDoneTotal() - blocksBefore + completedBlocks;
        }
        // §26.4 sampling (#68): recordTick measures the tick-cycle gap
        // against the previous call — the first tick of a session records
        // counters only.
        TickMetrics.INSTANCE.recordTick(hadEditWork, editNanos, blocksDelta);
    }

    /**
     * World-lifetime scoping (#60): history, clipboards and in-flight
     * jobs are per-world session state — an integrated server can open
     * another world in-process under the same player UUIDs (§8.2). Jobs
     * that survived into the next session would record old-world captures
     * under the same UUIDs, so they are dropped here — no terminal reply
     * (the session ended; the log line is the audit record, §25.3) with
     * their job slots released, and the tick-metrics windows reset with
     * them (#68). Clipboards clear with the world they captured in
     * (#135 — a clipboard's descriptors name blocks of THAT world's
     * registries). Shared column-ticket counts reset too (#69 review) —
     * the world that held the pins is gone, and stale counts would
     * suppress ticket adds in the next world. A dedicated server runs one
     * world per process, so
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
        ClipboardStore.INSTANCE.clear();
        TickMetrics.INSTANCE.clear();
        OpJob.clearColumnTicketRefs();
    }
}
