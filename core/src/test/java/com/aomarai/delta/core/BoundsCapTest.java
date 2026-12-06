package com.aomarai.delta.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Tests that caps are enforced before any access or allocation (§hard
 * rule 4: bounds-check and cap sizes before allocation; the server never
 * trusts client-supplied sizes). The typed code is E_TOO_LARGE (§22.6).
 */
class BoundsCapTest {

    @Test
    void exceedingCapThrowsTooLargeBeforeAnyWork() {
        long[] declared = {1L, 2L};
        FakeWorld world = new FakeWorld(declared, declared.length);

        int excessLength = FakeWorld.MAX_POSITIONS_PER_CALL + 1;
        long[] oversizedPositions = new long[excessLength];
        int[] oversizedOut = new int[excessLength];

        DeltaException thrown = assertThrows(DeltaException.class,
                () -> world.readStates(oversizedPositions, excessLength, oversizedOut));

        assertEquals(ErrorCode.E_TOO_LARGE, thrown.code());
        // Cap enforced before touching the store: counter stays at zero.
        assertEquals(0, world.validReadCount());
    }
}
