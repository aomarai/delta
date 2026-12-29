package com.aomarai.delta.core;

import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Block colour cache (M15, #282): block id → Lab, invalidated on pack
 * reload so tinted blocks re-sample from the new textures.
 */
@NullMarked
public final class BlockColourMap {

    private final Map<String, BlockColourComputation.Lab> cache = new HashMap<>();

    /** Lab for a block id, or {@code null} when not cached. */
    public BlockColourComputation.@Nullable Lab get(String blockId) {
        return cache.get(blockId);
    }

    public void put(String blockId, int r, int g, int b) {
        cache.put(blockId, BlockColourComputation.fromRgb(r, g, b));
    }

    /** Drop all cached colours (pack reload). */
    public void invalidate() {
        cache.clear();
    }

    public int size() {
        return cache.size();
    }
}
