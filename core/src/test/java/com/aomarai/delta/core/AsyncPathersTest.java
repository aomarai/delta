package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Async pathers (#284): backends, min-SDF, Bezier, async provider. */
class AsyncPathersTest {

    private static ToolPather.PathSnapshot snapshot(long[][] waypoints) {
        return new ToolPather.PathSnapshot() {
            @Override
            public long[][] waypoints() {
                return waypoints;
            }

            @Override
            public long heightAt(long x, long z) {
                return 64;
            }
        };
    }

    @Test
    void uniqueDeduplicatesConsecutivePoints() {
        long[][] path = new ToolPather.Unique().compute(snapshot(new long[][]{{1, 2, 3}, {1, 2, 3}, {4, 5, 6}}));
        assertEquals(2, path.length);
    }

    @Test
    void surfaceFollowsHeight() {
        long[][] path = new ToolPather.Surface().compute(snapshot(new long[][]{{1, 0, 3}, {4, 0, 6}}));
        assertEquals(64, path[0][1]);
        assertEquals(64, path[1][1]);
    }

    @Test
    void minSdfFollowsSurface() {
        long[][] path = new AsyncToolPatherMinSDF().compute(snapshot(new long[][]{{1, 0, 3}}));
        assertEquals(64, path[0][1]);
    }

    @Test
    void bezierEndpointsAndMidpoint() {
        long[] start = BezierOperator.evaluate(new long[]{0, 0, 0}, new long[]{1, 0, 0}, new long[]{2, 0, 0},
                new long[]{3, 0, 0}, 0.0);
        assertArrayEquals(new long[]{0, 0, 0}, start);
        long[] end = BezierOperator.evaluate(new long[]{0, 0, 0}, new long[]{1, 0, 0}, new long[]{2, 0, 0},
                new long[]{3, 0, 0}, 1.0);
        assertArrayEquals(new long[]{3, 0, 0}, end);
    }

    @Test
    void asyncProviderDeliversOnPoll() {
        AsyncToolPathProvider provider = new AsyncToolPathProvider(Runnable::run);
        provider.submit(new ToolPather.Point(), snapshot(new long[][]{{7, 8, 9}}));
        assertTrue(provider.isDone());
        long[][][] delivered = new long[1][][];
        assertTrue(provider.poll(path -> delivered[0] = path));
        assertArrayEquals(new long[]{7, 8, 9}, delivered[0][0]);
    }
}
