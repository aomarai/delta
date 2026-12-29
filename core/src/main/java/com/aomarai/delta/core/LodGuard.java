package com.aomarai.delta.core;

import java.util.HashSet;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

/**
 * LOD guard (M15, #288): distance-rendering mods render low-detail
 * chunks beyond real chunk range. Raycasts and previews must only run
 * over real chunks; edits against LOD-only regions are refused with a
 * typed error. Real chunks are registered by the server as they load.
 */
@NullMarked
public final class LodGuard {

    /** Typed refusal for edits against LOD-only regions. */
    public static final class LodRefusal extends IllegalArgumentException {
        public LodRefusal(long chunkX, long chunkZ) {
            super("edit targets LOD-only region at chunk (" + chunkX + ", " + chunkZ + ")");
        }

        public ErrorCode code() {
            return ErrorCode.E_LOD_REGION;
        }
    }

    private final Set<Long> realChunks = new HashSet<>();

    private static long key(long chunkX, long chunkZ) {
        return (chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    /** Register a chunk as real (server-side, on chunk load). */
    public void registerRealChunk(long chunkX, long chunkZ) {
        realChunks.add(key(chunkX, chunkZ));
    }

    /** Whether the chunk is real (not LOD-only). */
    public boolean isRealChunk(long chunkX, long chunkZ) {
        return realChunks.contains(key(chunkX, chunkZ));
    }

    /** Whether a raycast/preview may run at this chunk. */
    public boolean mayRaycast(long chunkX, long chunkZ) {
        return isRealChunk(chunkX, chunkZ);
    }

    /** Refuse edits against LOD-only regions. */
    public void checkEdit(long chunkX, long chunkZ) {
        if (!isRealChunk(chunkX, chunkZ)) {
            throw new LodRefusal(chunkX, chunkZ);
        }
    }
}
