package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Job-slot accounting at submission (#86): the slot OpPipeline
 * acquires for an owned job must come back whenever submission
 * fails — between acquire and scheduler ownership the job build or
 * the queue itself can throw, and a stranded slot would inflate the
 * player's in-flight count until the session ends (§26.1, hard
 * rule: every failure path releases what it took).
 */
class OpPipelineTest {

    private static final UUID OWNER = UUID.nameUUIDFromBytes("submit-failure".getBytes());
    private static final UUID OWNER_ERROR = UUID.nameUUIDFromBytes("submit-error".getBytes());

    @Test
    void submitFailureAfterAcquireReleasesTheSlot() {
        assertEquals(0, JobTracker.INSTANCE.inFlight(OWNER));
        assertThrows(IllegalStateException.class, () -> OpPipeline.submitUnderSlot(() -> {
            assertEquals(1, JobTracker.INSTANCE.inFlight(OWNER), "slot held during the build");
            throw new IllegalStateException("job build failed");
        }, OWNER));
        assertEquals(0, JobTracker.INSTANCE.inFlight(OWNER), "slot released on failure");
    }

    @Test
    void submitFailureWithErrorReleasesTheSlot() {
        assertEquals(0, JobTracker.INSTANCE.inFlight(OWNER_ERROR));
        assertThrows(Error.class, () -> OpPipeline.submitUnderSlot(() -> {
            // An explicit check, not assertEquals: AssertionFailedError is
            // itself an Error and would satisfy the expectation below.
            if (JobTracker.INSTANCE.inFlight(OWNER_ERROR) != 1) {
                throw new IllegalStateException("slot not acquired before the build");
            }
            throw new Error("job build blew up");
        }, OWNER_ERROR));
        assertEquals(0, JobTracker.INSTANCE.inFlight(OWNER_ERROR), "slot released on Error");
    }
}
