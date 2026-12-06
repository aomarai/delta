package com.aomarai.delta.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests that the harness poisons out-of-set reads (§hard rule 5:
 * operations declare their read set; out-of-set reads are poisoned by
 * the test harness) and surface typed error codes (§22.6).
 */
class ReadSetPoisoningTest {

    @Test
    void inSetReadDoesNotPoison() {
        long[] declared = {10L};
        FakeWorld world = new FakeWorld(declared, 1);

        long[] positions = {10L};
        int[] out = new int[1];
        world.readStates(positions, 1, out);

        assertFalse(world.isPoisoned());
        assertEquals(1, world.validReadCount());
    }

    @Test
    void outOfSetReadPoisonsAndThrowsMalformed() {
        long[] declared = {10L};
        FakeWorld world = new FakeWorld(declared, 1);

        long[] positions = {20L}; // outside the declared read set
        int[] out = new int[1];

        DeltaException thrown = assertThrows(DeltaException.class,
                () -> world.readStates(positions, 1, out));

        assertEquals(ErrorCode.E_MALFORMED, thrown.code());
        assertTrue(world.isPoisoned());
    }
}
