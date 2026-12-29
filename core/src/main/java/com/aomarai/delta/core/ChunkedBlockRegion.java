package com.aomarai.delta.core;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

/**
 * A chunked block region (M10, #224): 16³ sections over a bounded box.
 * Each section holds a flat {@code int[4096]} of descriptor ids (-1 =
 * empty); ids are palette indices owned by the caller, never resolved
 * here. Sections are allocated lazily on first write; reads of
 * unallocated sections return -1. The region is single-threaded.
 *
 * <p>Descriptor ids are opaque ints — the region never interprets them.
 * Callers resolve ids to {@link BlockDescriptor}s at the boundary.
 */
@NullMarked
public final class ChunkedBlockRegion {

    /** Section edge length in blocks. */
    public static final int SECTION_SIZE = 16;
    /** Cells per section (16³). */
    public static final int SECTION_CELLS = SECTION_SIZE * SECTION_SIZE * SECTION_SIZE;
    /** Sentinel for an empty cell. */
    public static final int EMPTY = -1;

    private final long minX;
    private final long minY;
    private final long minZ;
    private final long maxX;
    private final long maxY;
    private final long maxZ;

    private final Map<Long, int[]> sections = new HashMap<>();
    private long nonEmptyCount = 0;

    public ChunkedBlockRegion(long minX, long minY, long minZ,
            long maxX, long maxY, long maxZ) {
        if (maxX < minX || maxY < minY || maxZ < minZ) {
            throw new IllegalArgumentException("empty bounds");
        }
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
    }

    public long minX() {
        return minX;
    }

    public long minY() {
        return minY;
    }

    public long minZ() {
        return minZ;
    }

    public long maxX() {
        return maxX;
    }

    public long maxY() {
        return maxY;
    }

    public long maxZ() {
        return maxZ;
    }

    public boolean contains(long x, long y, long z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    /** Descriptor id at the position, or {@link #EMPTY} when unset/outside bounds. */
    public int get(long x, long y, long z) {
        if (!contains(x, y, z)) {
            return EMPTY;
        }
        int[] section = sections.get(sectionKey(x, y, z));
        return section == null ? EMPTY : section[localIndex(x, y, z)];
    }

    /**
     * Set the descriptor id at the position. Writing {@link #EMPTY}
     * clears the cell. Out-of-bounds writes throw.
     */
    public void set(long x, long y, long z, int descriptorId) {
        if (!contains(x, y, z)) {
            throw new IllegalArgumentException(
                    "position outside region bounds: (" + x + ", " + y + ", " + z + ")");
        }
        long key = sectionKey(x, y, z);
        int[] section = sections.computeIfAbsent(key, k -> {
            int[] fresh = new int[SECTION_CELLS];
            Arrays.fill(fresh, EMPTY);
            return fresh;
        });
        int index = localIndex(x, y, z);
        int previous = section[index];
        if (previous == descriptorId) {
            return;
        }
        section[index] = descriptorId;
        if (previous == EMPTY && descriptorId != EMPTY) {
            nonEmptyCount++;
        } else if (previous != EMPTY && descriptorId == EMPTY) {
            nonEmptyCount--;
        }
    }

    /** Number of non-empty cells (incrementally maintained). */
    public long nonEmptyCount() {
        return nonEmptyCount;
    }

    public int sectionCount() {
        return sections.size();
    }

    public void clear() {
        sections.clear();
        nonEmptyCount = 0;
    }

    private static long sectionKey(long x, long y, long z) {
        long sx = Math.floorDiv(x, SECTION_SIZE);
        long sy = Math.floorDiv(y, SECTION_SIZE);
        long sz = Math.floorDiv(z, SECTION_SIZE);
        // 21 bits per axis (±1M blocks) — ample for any edit region.
        return ((sx & 0x1FFFFFL) << 42) | ((sy & 0x1FFFFFL) << 21) | (sz & 0x1FFFFFL);
    }

    private static int localIndex(long x, long y, long z) {
        int lx = Math.floorMod(x, SECTION_SIZE);
        int ly = Math.floorMod(y, SECTION_SIZE);
        int lz = Math.floorMod(z, SECTION_SIZE);
        return (ly * SECTION_SIZE + lz) * SECTION_SIZE + lx;
    }

    @Override
    public String toString() {
        return "ChunkedBlockRegion[" + minX + "," + minY + "," + minZ + " -> "
                + maxX + "," + maxY + "," + maxZ + "] sections=" + sections.size()
                + " nonEmpty=" + nonEmptyCount;
    }
}
