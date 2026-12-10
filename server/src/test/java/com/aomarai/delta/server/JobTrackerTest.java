package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * In-flight job counting (#44): the cap policy lives in {@link OpAdmission};
 * this class only counts, and drops idle players so the map never grows
 * with disconnected clients.
 */
class JobTrackerTest {

    private static final UUID ALICE = UUID.nameUUIDFromBytes("alice".getBytes());
    private static final UUID BOB = UUID.nameUUIDFromBytes("bob".getBytes());

    @Test
    void startsAtZero() {
        JobTracker tracker = new JobTracker();
        assertEquals(0, tracker.inFlight(ALICE));
        assertEquals(0, tracker.trackedPlayers());
    }

    @Test
    void acquireAndReleaseTrackPerPlayer() {
        JobTracker tracker = new JobTracker();
        tracker.acquire(ALICE);
        tracker.acquire(ALICE);
        tracker.acquire(BOB);
        assertEquals(2, tracker.inFlight(ALICE));
        assertEquals(1, tracker.inFlight(BOB));
        assertEquals(2, tracker.trackedPlayers());

        tracker.release(ALICE);
        assertEquals(1, tracker.inFlight(ALICE));
        tracker.release(ALICE);
        assertEquals(0, tracker.inFlight(ALICE));
        assertEquals(1, tracker.trackedPlayers(), "entry dropped at zero");
        assertEquals(1, tracker.inFlight(BOB), "other players unaffected");
    }

    @Test
    void releaseOfUnknownPlayerIsNoOp() {
        JobTracker tracker = new JobTracker();
        tracker.release(ALICE);
        assertEquals(0, tracker.inFlight(ALICE));
        assertEquals(0, tracker.trackedPlayers());
    }

    @Test
    void interleavedJobsNeverGoNegative() {
        JobTracker tracker = new JobTracker();
        tracker.acquire(ALICE);
        tracker.release(ALICE);
        tracker.release(ALICE); // double release: clamped by entry removal
        assertEquals(0, tracker.inFlight(ALICE));
        assertEquals(0, tracker.trackedPlayers());
    }
}
