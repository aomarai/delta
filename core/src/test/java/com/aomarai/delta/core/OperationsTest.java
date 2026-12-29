package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OperationsTest {

    private static ChunkedBlockRegion region() {
        return new ChunkedBlockRegion(-2, -2, -2, 2, 2, 2);
    }

    @Test
    void fillFlags() {
        ChunkedBlockRegion region = region();
        Operations.fill(region, 0, 0, 0, 2, 2, 2, 7,
                Set.of(Operations.FillFlag.INSIDE));
        assertEquals(7, region.get(1, 1, 1)); // interior
        assertEquals(ChunkedBlockRegion.EMPTY, region.get(0, 0, 0)); // corner
        ChunkedBlockRegion walls = region();
        Operations.fill(walls, 0, 0, 0, 2, 2, 2, 7,
                Set.of(Operations.FillFlag.WALLS));
        assertEquals(7, walls.get(0, 0, 0));
        assertEquals(ChunkedBlockRegion.EMPTY, walls.get(1, 1, 1));
    }

    @Test
    void hollowKeepsShell() {
        ChunkedBlockRegion region = region();
        Operations.hollow(region, 0, 0, 0, 1, 1, 1, 7);
        assertEquals(7, region.get(0, 0, 0));
        assertEquals(7, region.get(1, 1, 1));
    }

    @Test
    void gravityDrops() {
        ChunkedBlockRegion region = region();
        region.set(0, 1, 0, 5);
        Operations.simulateGravity(region, -1, -1, -1, 1, 1, 1);
        assertEquals(5, region.get(0, -1, 0));
        assertEquals(ChunkedBlockRegion.EMPTY, region.get(0, 1, 0));
    }

    @Test
    void analyzeCounts() {
        ChunkedBlockRegion region = region();
        region.set(0, 0, 0, 1);
        region.set(1, 0, 0, 1);
        region.set(2, 0, 0, 2);
        Map<Integer, Integer> counts = Operations.analyze(region, 0, 0, 0, 2, 0, 0);
        assertEquals(2, counts.get(1));
        assertEquals(1, counts.get(2));
    }

    @Test
    void typeReplaceAndDrain() {
        ChunkedBlockRegion region = region();
        region.set(0, 0, 0, 1);
        Operations.typeReplace(region, -1, -1, -1, 1, 1, 1, 1, 9);
        assertEquals(9, region.get(0, 0, 0));
        region.set(0, 0, 0, 1000);
        Operations.drain(region, -1, -1, -1, 1, 1, 1);
        assertEquals(ChunkedBlockRegion.EMPTY, region.get(0, 0, 0));
    }
}
