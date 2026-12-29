package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Pather backends (M15, #284): compute a path over a snapshot without
 * mutating the world. {@link Unique} deduplicates waypoints,
 * {@link Surface} follows a height function, {@link Point} samples a
 * single point. All three read only the immutable snapshot passed in
 * (hard rule 3: off-thread computation against immutable snapshots).
 */
@NullMarked
public sealed interface ToolPather permits ToolPather.Unique, ToolPather.Surface, ToolPather.Point,
        AsyncToolPatherMinSDF {

    /** Compute the path as an array of {@code [x, y, z]} points. */
    long[][] compute(PathSnapshot snapshot);

    /** Deduplicating pather: drops consecutive duplicate waypoints. */
    record Unique() implements ToolPather {
        @Override
        public long[][] compute(PathSnapshot snapshot) {
            long[][] waypoints = snapshot.waypoints();
            long[][] out = new long[waypoints.length][];
            int n = 0;
            for (long[] point : waypoints) {
                if (n == 0 || !same(out[n - 1], point)) {
                    out[n++] = point;
                }
            }
            return java.util.Arrays.copyOf(out, n);
        }

        private static boolean same(long[] a, long[] b) {
            return a[0] == b[0] && a[1] == b[1] && a[2] == b[2];
        }
    }

    /** Surface pather: follows a height function over the waypoints. */
    record Surface() implements ToolPather {
        @Override
        public long[][] compute(PathSnapshot snapshot) {
            long[][] waypoints = snapshot.waypoints();
            long[][] out = new long[waypoints.length][];
            for (int i = 0; i < waypoints.length; i++) {
                out[i] = new long[]{waypoints[i][0], snapshot.heightAt(waypoints[i][0], waypoints[i][2]),
                        waypoints[i][2]};
            }
            return out;
        }
    }

    /** Point pather: samples the first waypoint only. */
    record Point() implements ToolPather {
        @Override
        public long[][] compute(PathSnapshot snapshot) {
            if (snapshot.waypoints().length == 0) {
                return new long[0][];
            }
            return new long[][]{snapshot.waypoints()[0]};
        }
    }

    /** Immutable snapshot for path computation. */
    interface PathSnapshot {
        long[][] waypoints();

        long heightAt(long x, long z);
    }
}
