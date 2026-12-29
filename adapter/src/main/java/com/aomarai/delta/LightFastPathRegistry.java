package com.aomarai.delta;

/**
 * Fast-path light chunk registry (M15, #286): chunks registered here
 * defer vanilla light propagation to the batched queue. Plain holder
 * (not a mixin) so mixin classes can read it without non-private
 * static members. Registration is server-side only.
 */
public final class LightFastPathRegistry {

    private static final java.util.Set<net.minecraft.world.level.ChunkPos> FAST_CHUNKS =
            new java.util.HashSet<>();

    private LightFastPathRegistry() {}

    /** Register a chunk for fast-path light propagation. */
    public static void registerFastChunk(net.minecraft.world.level.ChunkPos chunk) {
        FAST_CHUNKS.add(chunk);
    }

    /** Clear all fast-path registrations. */
    public static void clearFastChunks() {
        FAST_CHUNKS.clear();
    }

    /** Whether the chunk is registered for fast-path propagation. */
    public static boolean isFastChunk(net.minecraft.world.level.ChunkPos chunk) {
        return FAST_CHUNKS.contains(chunk);
    }
}
