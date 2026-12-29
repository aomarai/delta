package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * High-detail voxelization (M15, #282): a block shape described by a
 * solidity predicate over a sub-block grid, sampled at
 * {@link #RESOLUTION} divisions per axis. Used by the path tool and
 * voxel-accurate tools to know which sub-block cells a block occupies.
 */
@NullMarked
public final class HDVoxelMap {

    /** Sub-block divisions per axis (observed high-detail grid). */
    public static final int RESOLUTION = 4;

    private final boolean[] cells;

    public HDVoxelMap(java.util.function.Predicate<int[]> solid) {
        cells = new boolean[RESOLUTION * RESOLUTION * RESOLUTION];
        for (int x = 0; x < RESOLUTION; x++) {
            for (int y = 0; y < RESOLUTION; y++) {
                for (int z = 0; z < RESOLUTION; z++) {
                    cells[index(x, y, z)] = solid.test(new int[]{x, y, z});
                }
            }
        }
    }

    /** True when the sub-block cell is solid. */
    public boolean solid(int x, int y, int z) {
        if (x < 0 || x >= RESOLUTION || y < 0 || y >= RESOLUTION || z < 0 || z >= RESOLUTION) {
            return false;
        }
        return cells[index(x, y, z)];
    }

    /** Fraction of solid cells (0..1). */
    public double solidity() {
        int count = 0;
        for (boolean cell : cells) {
            if (cell) {
                count++;
            }
        }
        return (double) count / cells.length;
    }

    private static int index(int x, int y, int z) {
        return (y * RESOLUTION + z) * RESOLUTION + x;
    }
}
