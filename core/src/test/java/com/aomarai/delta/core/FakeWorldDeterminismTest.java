package com.aomarai.delta.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Property-style tests for the §11 determinism laws: same inputs produce
 * identical results; the backing store maps positions through fixed
 * arithmetic only (no clocks, thread ids or environment values).
 */
class FakeWorldDeterminismTest {

    @Test
    void identicalInputsProduceIdenticalResults() {
        long[] declared = {1L, 2L, 3L};
        FakeWorld world = new FakeWorld(declared, declared.length);

        long[] positions = {1L, 2L};
        int[] outA = new int[2];
        int[] outB = new int[2];
        world.readStates(positions, 2, outA);
        world.readStates(positions, 2, outB);

        assertEquals(outA[0], outB[0]);
        assertEquals(outA[1], outB[1]);
        // Deterministic counter: two calls of two in-set reads each.
        assertEquals(4, world.validReadCount());
    }

    @Test
    void repeatedSinglePositionReadsAreStable() {
        long[] declared = {7L};
        FakeWorld world = new FakeWorld(declared, 1);

        long[] positions = {7L};
        int[] first = new int[1];
        int[] second = new int[1];
        world.readStates(positions, 1, first);
        world.readStates(positions, 1, second);

        assertEquals(first[0], second[0]);
    }
}
