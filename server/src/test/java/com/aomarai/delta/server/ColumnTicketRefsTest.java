package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Shared column-ticket reference semantics (#69 review): two jobs parked
 * on the same column share one pin, and the first to finish must not
 * remove it while the other still needs it. The reference counts are
 * registry-free arithmetic, so they test without a level (no registry
 * bootstrap exists in the unit-test source set).
 */
class ColumnTicketRefsTest {

    @AfterEach
    void dropShares() {
        OpJob.clearColumnTicketRefs();
    }

    @Test
    void firstShareTakesThePinLastShareReleasesIt() {
        assertTrue(OpJob.addColumnRef(7L), "the first share must add the ticket");
        assertFalse(OpJob.addColumnRef(7L), "the second share must not touch the pin");
        assertFalse(OpJob.removeColumnRef(7L), "one share left: the pin stays");
        assertTrue(OpJob.removeColumnRef(7L), "the last share is gone: the pin must go");
    }

    @Test
    void columnsTrackSharesIndependently() {
        assertTrue(OpJob.addColumnRef(11L));
        assertTrue(OpJob.addColumnRef(22L));
        assertTrue(OpJob.removeColumnRef(11L), "column 11 lost its last share");
        assertFalse(OpJob.addColumnRef(22L), "column 22 still holds its own share");
        assertFalse(OpJob.removeColumnRef(22L));
        assertTrue(OpJob.removeColumnRef(22L));
    }

    @Test
    void serverStopDropsStaleShares() {
        assertTrue(OpJob.addColumnRef(33L));
        OpJob.clearColumnTicketRefs();
        assertTrue(OpJob.addColumnRef(33L),
                "a stale share must not suppress the next world's ticket add");
    }
}
