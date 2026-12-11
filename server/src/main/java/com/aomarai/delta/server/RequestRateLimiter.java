package com.aomarai.delta.server;

import com.aomarai.delta.DeltaConfig;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-player request rate limiter (§26.1 {@code limits.requests_per_second},
 * §20.12 "requests/sec small + burst"): an integer token bucket per player.
 * A new bucket starts full; tokens refill at a fixed rate up to the burst
 * capacity; a request consumes one token or is rate-limited. Buckets idle
 * for an hour are evicted so a long-running server does not accumulate
 * entries for players who left.
 *
 * <p>Threading: handlers run on the main thread (registration pins
 * {@code HandlerThread.MAIN}), so bucket mutation is single-writer; the map
 * itself is concurrent so lookup and eviction never observe a torn
 * structure. The clock is a parameter, never read inside (§21.9
 * determinism): callers pass {@code System.nanoTime()}, tests pass
 * explicit values.
 */
public final class RequestRateLimiter {

    /**
     * Lazily constructed shared instance (op handler + console path). The
     * holder — not this class's initializer — builds it, so unit tests
     * that instantiate with explicit parameters never trigger the config
     * read in the production constructor (which would throw before config
     * load); in production the first op request arrives long after config
     * load, so the §26.1-configured rate applies from the first request.
     */
    private static final class Holder {
        static final RequestRateLimiter INSTANCE = new RequestRateLimiter();
    }

    /** The shared, config-driven instance; tests build their own. */
    public static RequestRateLimiter instance() {
        return Holder.INSTANCE;
    }

    /** Burst capacity: a full bucket lets 10 requests through at once. */
    static final int DEFAULT_BURST_CAPACITY = 10;

    /** Cap on tracked players; beyond it, idle buckets are evicted. */
    static final int DEFAULT_MAX_TRACKED_PLAYERS = 10_000;

    /** A bucket untouched for an hour is evicted (§26.1; named constant). */
    static final long DEFAULT_IDLE_EVICT_NANOS = 3_600_000_000_000L;

    private static final class Bucket {
        int tokens;
        long lastRefillNanos;

        Bucket(int tokens, long lastRefillNanos) {
            this.tokens = tokens;
            this.lastRefillNanos = lastRefillNanos;
        }
    }

    private final long refillIntervalNanos;
    private final int burstCapacity;
    private final int maxTrackedPlayers;
    private final long idleEvictNanos;
    private final Map<UUID, Bucket> buckets = new ConcurrentHashMap<>();

    /**
     * Production parameters (§26.1). The refill cadence comes from server
     * config at construction (#47: adjustable without a code change); the
     * {@link #instance()} holder defers construction until the first op
     * request — long after config load — and unit tests never construct
     * it, so the config read never runs in a test JVM (where an unloaded
     * config value throws). Burst capacity, tracking cap and eviction stay
     * named constants (§26.1).
     */
    public RequestRateLimiter() {
        this(1_000_000_000L / DeltaConfig.REQUESTS_PER_SECOND.getAsInt(),
                DEFAULT_BURST_CAPACITY, DEFAULT_MAX_TRACKED_PLAYERS,
                DEFAULT_IDLE_EVICT_NANOS);
    }

    /** Test seam: every threshold explicit, no clock reads inside. */
    RequestRateLimiter(long refillIntervalNanos, int burstCapacity,
            int maxTrackedPlayers, long idleEvictNanos) {
        this.refillIntervalNanos = refillIntervalNanos;
        this.burstCapacity = burstCapacity;
        this.maxTrackedPlayers = maxTrackedPlayers;
        this.idleEvictNanos = idleEvictNanos;
    }

    /**
     * Consumes one token for the player, or reports the player is
     * rate-limited. The call always advances the bucket's refill state —
     * even a refused request — so a client cannot bank idle time against a
     * later burst (§20.12).
     *
     * @param nowNanos monotonic-ish clock reading; supplied by the caller
     *        (§21.9: no clock reads inside the limiter)
     * @return true when the request may proceed, false when rate-limited
     */
    public boolean tryConsume(UUID player, long nowNanos) {
        Bucket bucket = buckets.computeIfAbsent(player,
                p -> new Bucket(burstCapacity, nowNanos));
        long elapsedNanos = Math.max(0L, nowNanos - bucket.lastRefillNanos);
        long refills = elapsedNanos / refillIntervalNanos;
        if (refills > 0) {
            // Fractional tokens are discarded but the time remainder is
            // kept: lastRefillNanos advances by whole refill intervals
            // only, so sub-interval drift never accumulates into bursts.
            bucket.tokens = (int) Math.min((long) burstCapacity,
                    (long) bucket.tokens + refills);
            bucket.lastRefillNanos += refills * refillIntervalNanos;
        }
        if (bucket.tokens <= 0) {
            return false;
        }
        bucket.tokens--;
        evictIdle(nowNanos);
        return true;
    }

    /** Tracked players (test seam + future metrics). */
    public int trackedPlayers() {
        return buckets.size();
    }

    private void evictIdle(long nowNanos) {
        if (buckets.size() <= maxTrackedPlayers) {
            return;
        }
        buckets.values().removeIf(bucket ->
                nowNanos - bucket.lastRefillNanos > idleEvictNanos);
    }
}
