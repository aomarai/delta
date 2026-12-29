package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Surface tools (M12, #236): elevation, slope, smooth, distort,
 * roughen, blend, extrude, weld/melt, and floodfill with leak
 * detection. All operate on a height function
 * {@code height(x, z)} over a grid — pure, so the surface ops run
 * headless and the client renders the result.
 */
@NullMarked
public final class SurfaceOps {

    private SurfaceOps() {}

    /** Raise or lower a height by {@code delta}. */
    public static int elevation(int height, int delta) {
        return height + delta;
    }

    /** Flatten a height toward the target slope line. */
    public static int slope(int height, int target, int slope) {
        return target + (int) Math.round((height - target) * (1.0 / Math.max(1, slope)));
    }

    /** Smooth: average with the four neighbors (one pass). */
    public static int smooth(int height, int north, int south, int east, int west) {
        return (int) Math.round((height + north + south + east + west) / 5.0f);
    }

    /** Distort: offset by seeded noise along the axis. */
    public static int distort(int height, int x, int z, double amount, long seed) {
        return height + (int) Math.round((Noise.noise2(x * 0.1, z * 0.1, seed) - 0.5) * amount);
    }

    /** Roughen: jitter by seeded noise. */
    public static int roughen(int height, int x, int z, double amount, long seed) {
        return height + (int) Math.round((Noise.noise2(x * 0.2, z * 0.2, seed) - 0.5) * amount);
    }

    /** Blend two heights by t in [0, 1]. */
    public static int blend(int a, int b, double t) {
        return (int) Math.round(a + (b - a) * t);
    }

    /** Extrude: push a height outward along its gradient direction. */
    public static int extrude(int height, int gradientX, int gradientZ, double amount) {
        return height + (int) Math.round(amount * Math.hypot(gradientX, gradientZ));
    }

    /** Weld: merge two heights, keeping the higher. */
    public static int weld(int a, int b) {
        return Math.max(a, b);
    }

    /** Melt: merge two heights, averaging. */
    public static int melt(int a, int b) {
        return (int) Math.round((a + b) / 2.0f);
    }

    /** Floodfill result with leak detection. */
    public record FloodResult(PositionSet filled, boolean leaked) {}

    /**
     * Flood-fill a surface mask from a seed; {@code inside} tests
     * whether a cell belongs to the surface. Leaks when the fill
     * reaches the {@code bounds} edge (the mask is open).
     */
    public static FloodResult floodfill(int x, int y, int z,
            java.util.function.Predicate<int[]> inside,
            int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
            int maxPositions) {
        java.util.Set<Long> visited = new java.util.HashSet<>();
        java.util.ArrayDeque<int[]> queue = new java.util.ArrayDeque<>();
        queue.add(new int[]{x, y, z});
        boolean leaked = false;
        while (!queue.isEmpty() && visited.size() < maxPositions) {
            int[] p = queue.poll();
            long key = PositionPack.pack(p[0], p[1], p[2]);
            if (!visited.add(key)) {
                continue;
            }
            if (!inside.test(p)) {
                continue;
            }
            if (p[0] == minX || p[0] == maxX || p[1] == minY || p[1] == maxY
                    || p[2] == minZ || p[2] == maxZ) {
                leaked = true;
            }
            int[][] neighbors = {
                    {p[0] + 1, p[1], p[2]}, {p[0] - 1, p[1], p[2]},
                    {p[0], p[1] + 1, p[2]}, {p[0], p[1] - 1, p[2]},
                    {p[0], p[1], p[2] + 1}, {p[0], p[1], p[2] - 1}};
            for (int[] n : neighbors) {
                if (n[0] >= minX && n[0] <= maxX && n[1] >= minY && n[1] <= maxY
                        && n[2] >= minZ && n[2] <= maxZ
                        && !visited.contains(PositionPack.pack(n[0], n[1], n[2]))) {
                    queue.add(n);
                }
            }
        }
        PositionSet out = new PositionSet();
        for (long k : visited) {
            out.addPacked(k);
        }
        return new FloodResult(out, leaked);
    }
}
