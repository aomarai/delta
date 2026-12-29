package com.aomarai.delta.core;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

/**
 * A 6-neighborhood BFS distance field (M10, #224): distance from the
 * nearest seed in block steps (Manhattan). Built from a seed set
 * over a bounded box; positions outside the box are unreachable and
 * report {@link #UNREACHABLE}. Used by terrain-aware shape rasterizers
 * (distance to ground) and flood-fill leak detection.
 */
@NullMarked
public final class DistanceField {

    /** Distance for positions outside the field's box. */
    public static final int UNREACHABLE = -1;

    private static final int[][] NEIGHBORS = {
            {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private final Map<Long, Integer> distances;
    private final long minX;
    private final long minY;
    private final long minZ;
    private final long maxX;
    private final long maxY;
    private final long maxZ;

    private DistanceField(Map<Long, Integer> distances,
            long minX, long minY, long minZ, long maxX, long maxY, long maxZ) {
        this.distances = distances;
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
    }

    /**
     * Build the field over the inclusive box from the given seeds
     * (positions outside the box are ignored). BFS over 6-neighborhood.
     */
    public static DistanceField fromSeeds(PositionSet seeds,
            long minX, long minY, long minZ, long maxX, long maxY, long maxZ) {
        if (maxX < minX || maxY < minY || maxZ < minZ) {
            throw new IllegalArgumentException("empty bounds");
        }
        Map<Long, Integer> distances = new HashMap<>();
        ArrayDeque<Long> queue = new ArrayDeque<>();
        for (long packed : seeds.packedPositions()) {
            long x = PositionPack.x(packed);
            long y = PositionPack.y(packed);
            long z = PositionPack.z(packed);
            if (x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ) {
                long key = PositionPack.pack(x, y, z);
                if (distances.putIfAbsent(key, 0) == null) {
                    queue.add(key);
                }
            }
        }
        while (!queue.isEmpty()) {
            long current = queue.poll();
            int distance = java.util.Objects.requireNonNull(distances.get(current));
            long cx = PositionPack.x(current);
            long cy = PositionPack.y(current);
            long cz = PositionPack.z(current);
            for (int[] delta : NEIGHBORS) {
                long nx = cx + delta[0];
                long ny = cy + delta[1];
                long nz = cz + delta[2];
                if (nx < minX || nx > maxX || ny < minY || ny > maxY || nz < minZ || nz > maxZ) {
                    continue;
                }
                long key = PositionPack.pack(nx, ny, nz);
                if (distances.putIfAbsent(key, distance + 1) == null) {
                    queue.add(key);
                }
            }
        }
        return new DistanceField(distances, minX, minY, minZ, maxX, maxY, maxZ);
    }

    /** Distance from the nearest seed, or {@link #UNREACHABLE} outside the box. */
    public int distanceAt(long x, long y, long z) {
        if (x < minX || x > maxX || y < minY || y > maxY || z < minZ || z > maxZ) {
            return UNREACHABLE;
        }
        Integer distance = distances.get(PositionPack.pack(x, y, z));
        return distance == null ? UNREACHABLE : distance;
    }
}
