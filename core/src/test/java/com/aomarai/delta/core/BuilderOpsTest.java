package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class BuilderOpsTest {

    private static ChunkedBlockRegion region(int min, int max) {
        return new ChunkedBlockRegion(min, min, min, max, max, max);
    }

    @Test
    void moveCopiesWithOffset() {
        ChunkedBlockRegion source = region(-2, 2);
        source.set(0, 0, 0, 7);
        ChunkedBlockRegion dest = region(-2, 4);
        BuilderOps.move(source, dest, 2, 0, 0, 0);
        assertEquals(7, dest.get(2, 0, 0));
        assertEquals(ChunkedBlockRegion.EMPTY, dest.get(0, 0, 0));
    }

    @Test
    void keepExistingSkipsOccupied() {
        ChunkedBlockRegion source = region(-2, 2);
        source.set(0, 0, 0, 7);
        ChunkedBlockRegion dest = region(-2, 2);
        dest.set(0, 0, 0, 3);
        BuilderOps.move(source, dest, 0, 0, 0, BuilderOps.KEEP_EXISTING);
        assertEquals(3, dest.get(0, 0, 0));
    }

    @Test
    void mirrorReflects() {
        ChunkedBlockRegion source = region(-2, 2);
        source.set(1, 0, 0, 9);
        ChunkedBlockRegion dest = region(-2, 2);
        BuilderOps.mirror(source, dest, 0, 0, 0);
        assertEquals(9, dest.get(-1, 0, 0));
    }

    @Test
    void stackRepeats() {
        ChunkedBlockRegion source = new ChunkedBlockRegion(0, 0, 0, 1, 1, 1);
        source.set(0, 0, 0, 5);
        ChunkedBlockRegion dest = new ChunkedBlockRegion(0, 0, 0, 5, 1, 1);
        BuilderOps.stack(source, dest, 0, 3, BuilderOps.COPY_AIR);
        assertEquals(5, dest.get(0, 0, 0));
        assertEquals(5, dest.get(2, 0, 0));
        assertEquals(5, dest.get(4, 0, 0));
    }
}
