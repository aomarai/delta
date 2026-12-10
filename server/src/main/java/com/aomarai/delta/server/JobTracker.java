package com.aomarai.delta.server;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Per-player in-flight job counter (§26.1 {@code limits.max_jobs_per_player}
 * is enforced by {@link OpAdmission}, not here): how many jobs a player
 * currently has queued or running. The cap policy lives in admission so the
 * decision stays pure and unit-testable; this class only counts.
 *
 * <p>Entries are dropped when the count returns to zero, so the map holds
 * only players with live jobs. Threading: acquire/release happen on the
 * server thread (handlers run on {@code HandlerThread.MAIN}); the map and
 * counters are concurrent for safe iteration/eviction bookkeeping, and the
 * single-writer discipline means no lock is ever needed (§hard rule 3).
 */
public final class JobTracker {

    /** Shared instance the handler uses; tests build their own. */
    public static final JobTracker INSTANCE = new JobTracker();

    private final Map<UUID, AtomicInteger> inFlightByPlayer = new ConcurrentHashMap<>();

    /**
     * Jobs currently in flight for the player; 0 when the player has none
     * (the entry is absent).
     */
    public int inFlight(UUID player) {
        AtomicInteger count = inFlightByPlayer.get(player);
        return count == null ? 0 : count.get();
    }

    /**
     * Records one job starting. Called only after admission passed, so the
     * count stays below the cap by construction (#45's real pipeline keeps
     * this invariant across the job lifecycle).
     */
    public void acquire(UUID player) {
        inFlightByPlayer.computeIfAbsent(player, key -> new AtomicInteger(0))
                .incrementAndGet();
    }

    /**
     * Records one job finishing; the entry is removed when the count hits
     * zero so idle players never occupy map space.
     */
    public void release(UUID player) {
        inFlightByPlayer.compute(player, (key, count) -> {
            if (count == null) {
                return null;
            }
            int next = count.decrementAndGet();
            return next > 0 ? count : null;
        });
    }

    /** Players with at least one live job (test seam + future metrics). */
    public int trackedPlayers() {
        return inFlightByPlayer.size();
    }
}
