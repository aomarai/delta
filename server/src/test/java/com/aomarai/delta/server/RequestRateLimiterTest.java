package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Token-bucket behavior (#44, §26.1): burst capacity, refill cadence,
 * remainder accounting, backwards-clock clamping and idle eviction. The
 * clock is always an explicit parameter (§21.9: no clock reads inside).
 */
class RequestRateLimiterTest {

    private static final UUID ALICE = UUID.nameUUIDFromBytes("alice".getBytes());
    private static final UUID BOB = UUID.nameUUIDFromBytes("bob".getBytes());

    private static RequestRateLimiter limiter(long intervalNanos, int burst) {
        return new RequestRateLimiter(intervalNanos, burst, 10_000,
                RequestRateLimiter.DEFAULT_IDLE_EVICT_NANOS);
    }

    @Test
    void newBucketStartsFullAndDrains() {
        RequestRateLimiter limiter = limiter(1_000_000L, 3);
        assertTrue(limiter.tryConsume(ALICE, 0L));
        assertTrue(limiter.tryConsume(ALICE, 0L));
        assertTrue(limiter.tryConsume(ALICE, 0L));
        assertFalse(limiter.tryConsume(ALICE, 0L), "burst capacity exhausted");
    }

    @Test
    void tokensRefillAtTheConfiguredRate() {
        long interval = 1_000_000L;
        RequestRateLimiter limiter = limiter(interval, 2);
        assertTrue(limiter.tryConsume(ALICE, 0L));
        assertTrue(limiter.tryConsume(ALICE, 0L));
        assertFalse(limiter.tryConsume(ALICE, interval - 1), "one nanos early: no refill");
        assertTrue(limiter.tryConsume(ALICE, interval), "first refill interval elapsed");
        assertFalse(limiter.tryConsume(ALICE, interval), "second token not yet refilled");
        assertTrue(limiter.tryConsume(ALICE, 2 * interval));
    }

    @Test
    void refillRemainderIsKeptNotSnappedToNow() {
        // Interval 100, burst 5. Drain fully, then refill exactly one
        // interval later: the next refill must land 100ns after the
        // remainder, not 100ns after "now" — sub-interval drift never
        // accumulates into a burst.
        long interval = 100L;
        RequestRateLimiter limiter = limiter(interval, 5);
        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.tryConsume(ALICE, 0L));
        }
        assertFalse(limiter.tryConsume(ALICE, 50L), "half an interval: no refill");
        assertTrue(limiter.tryConsume(ALICE, interval), "one interval: one token");
        assertFalse(limiter.tryConsume(ALICE, interval + 50L),
                "remainder kept: next token is a full interval after the last refill");
        assertTrue(limiter.tryConsume(ALICE, 2 * interval));
    }

    @Test
    void refusedRequestsDoNotConsumeFutureTokens() {
        // A rejection still advances the refill state, but never eats a
        // token that a later request could have used.
        long interval = 1_000_000L;
        RequestRateLimiter limiter = limiter(interval, 1);
        assertTrue(limiter.tryConsume(ALICE, 0L));
        assertFalse(limiter.tryConsume(ALICE, interval / 2), "refused mid-interval");
        assertTrue(limiter.tryConsume(ALICE, interval),
                "the refusal did not consume the refill that was due");
    }

    @Test
    void backwardsClockIsClampedWithoutCorruptingState() {
        long interval = 1_000_000L;
        RequestRateLimiter limiter = limiter(interval, 1);
        assertTrue(limiter.tryConsume(ALICE, 0L));
        assertTrue(limiter.tryConsume(ALICE, interval));
        // Clock jumps backwards: elapsed clamps to 0, no refill, and the
        // bucket's lastRefill must not move backwards or invent tokens.
        assertFalse(limiter.tryConsume(ALICE, interval - 500L));
        assertFalse(limiter.tryConsume(ALICE, interval),
                "lastRefill unchanged: no phantom refill from the backwards call");
        assertTrue(limiter.tryConsume(ALICE, 2 * interval));
    }

    @Test
    void idleBucketsAreEvictedBeyondTheCap() {
        long interval = 1_000L;
        long idleEvict = 10_000L;
        RequestRateLimiter limiter = new RequestRateLimiter(interval, 1, 2, idleEvict);
        assertTrue(limiter.tryConsume(ALICE, 0L));
        assertTrue(limiter.tryConsume(BOB, 0L));
        assertEquals(2, limiter.trackedPlayers());
        // A third player pushes past the cap; ALICE and BOB have been idle
        // for longer than the eviction window, the new bucket has not.
        assertTrue(limiter.tryConsume(UUID.randomUUID(), 50_000L));
        assertEquals(1, limiter.trackedPlayers(), "idle buckets evicted, fresh one kept");
        // The evicted player gets a fresh full bucket on return.
        assertTrue(limiter.tryConsume(ALICE, 50_000L));
        assertEquals(2, limiter.trackedPlayers());
    }

    @Test
    void bucketsArePerPlayer() {
        RequestRateLimiter limiter = limiter(1_000_000L, 1);
        assertTrue(limiter.tryConsume(ALICE, 0L));
        assertFalse(limiter.tryConsume(ALICE, 0L));
        assertTrue(limiter.tryConsume(BOB, 0L), "BOB has his own full bucket");
        assertFalse(limiter.tryConsume(BOB, 0L));
    }
}
