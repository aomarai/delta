package com.aomarai.delta.core;

import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

/**
 * A chunked boolean region (M10, #224): unbounded 16³ bit chunks
 * (4096 bits = 64 longs each). Single-threaded with a last-chunk
 * cache: the most recently accessed chunk stays pinned, so rasterizer
 * sweeps over one chunk avoid hash lookups. The true count is
 * maintained incrementally; {@link #validateCount()} recomputes it
 * from the chunks for tests and debug asserts.
 */
@NullMarked
public final class ChunkedBooleanRegion {

    /** Chunk edge length in blocks. */
    public static final int CHUNK_SIZE = 16;
    /** Bits per chunk (16³). */
    public static final int CHUNK_BITS = CHUNK_SIZE * CHUNK_SIZE * CHUNK_SIZE;
    /** Words per chunk. */
    public static final int CHUNK_WORDS = CHUNK_BITS / 64;

    private final Map<Long, long[]> chunks = new HashMap<>();
    private long count = 0;

    // Last-chunk cache.
    private long cachedKey;
    private long @org.jspecify.annotations.Nullable[] cachedChunk;
    private boolean cacheValid = false;

    /** True when the cell is set. */
    public boolean get(long x, long y, long z) {
        long[] chunk = chunks.get(chunkKey(x, y, z));
        if (chunk == null) {
            return false;
        }
        int index = localIndex(x, y, z);
        return (chunk[index >>> 6] & (1L << (index & 63))) != 0;
    }

    /** Set or clear the cell; the count adjusts only on change. */
    public void set(long x, long y, long z, boolean value) {
        long key = chunkKey(x, y, z);
        long[] chunk = chunkForWrite(key);
        int index = localIndex(x, y, z);
        long mask = 1L << (index & 63);
        boolean current = (chunk[index >>> 6] & mask) != 0;
        if (current == value) {
            return;
        }
        if (value) {
            chunk[index >>> 6] |= mask;
            count++;
        } else {
            chunk[index >>> 6] &= ~mask;
            count--;
        }
    }

    /** Number of set cells (incrementally maintained). */
    public long count() {
        return count;
    }

    /** Recompute the count from the chunks and compare with the incremental value. */
    public boolean validateCount() {
        long recomputed = 0;
        for (long[] chunk : chunks.values()) {
            for (long word : chunk) {
                recomputed += Long.bitCount(word);
            }
        }
        return recomputed == count;
    }

    public int chunkCount() {
        return chunks.size();
    }

    public void clear() {
        chunks.clear();
        count = 0;
        cacheValid = false;
    }

    private long[] chunkForWrite(long key) {
        if (cacheValid && key == cachedKey && cachedChunk != null) {
            return cachedChunk;
        }
        long[] chunk = chunks.computeIfAbsent(key, k -> new long[CHUNK_WORDS]);
        cachedKey = key;
        cachedChunk = chunk;
        cacheValid = true;
        return chunk;
    }

    private static long chunkKey(long x, long y, long z) {
        long cx = Math.floorDiv(x, CHUNK_SIZE);
        long cy = Math.floorDiv(y, CHUNK_SIZE);
        long cz = Math.floorDiv(z, CHUNK_SIZE);
        return ((cx & 0x1FFFFFL) << 42) | ((cy & 0x1FFFFFL) << 21) | (cz & 0x1FFFFFL);
    }

    private static int localIndex(long x, long y, long z) {
        int lx = Math.floorMod(x, CHUNK_SIZE);
        int ly = Math.floorMod(y, CHUNK_SIZE);
        int lz = Math.floorMod(z, CHUNK_SIZE);
        return (ly * CHUNK_SIZE + lz) * CHUNK_SIZE + lx;
    }
}
