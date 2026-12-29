package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Min-SDF async pather (M15, #284): computes a path as a signed
 * distance field over the snapshot, keeping the minimum distance per
 * column. Used by the painter tool for surface-following paths.
 */
@NullMarked
public final class AsyncToolPatherMinSDF implements ToolPather {

    /** The signed distance field over the snapshot, sampled per column. */
    public static final class SDF {
        private final long[][] waypoints;
        private final java.util.function.BiFunction<Long, Long, Long> heightAt;

        public SDF(long[][] waypoints, java.util.function.BiFunction<Long, Long, Long> heightAt) {
            this.waypoints = waypoints;
            this.heightAt = heightAt;
        }

        /** Minimum distance from the origin column to the surface. */
        public long minDistance(long x, long z) {
            long best = Long.MAX_VALUE;
            for (long[] point : waypoints) {
                long surfaceY = heightAt.apply(point[0], point[2]);
                long distance = Math.abs(point[1] - surfaceY);
                if (distance < best) {
                    best = distance;
                }
            }
            return best == Long.MAX_VALUE ? 0 : best;
        }
    }

    @Override
    public long[][] compute(ToolPather.PathSnapshot snapshot) {
        long[][] waypoints = snapshot.waypoints();
        long[][] out = new long[waypoints.length][];
        for (int i = 0; i < waypoints.length; i++) {
            long surfaceY = snapshot.heightAt(waypoints[i][0], waypoints[i][2]);
            out[i] = new long[]{waypoints[i][0], surfaceY, waypoints[i][2]};
        }
        return out;
    }
}
