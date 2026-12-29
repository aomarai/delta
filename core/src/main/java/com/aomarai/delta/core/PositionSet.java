package com.aomarai.delta.core;

import java.util.HashSet;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

/**
 * A set of packed block positions (M10, #224). Positions pack with
 * the vanilla layout (26 bits X, 12 bits Y, 26 bits Z) via
 * {@link PositionPack}; the set is a thin typed wrapper so callers
 * never hand-roll packing.
 */
@NullMarked
public final class PositionSet {

    private final Set<Long> positions = new HashSet<>();

    public boolean add(long x, long y, long z) {
        return positions.add(PositionPack.pack(x, y, z));
    }

    public boolean addPacked(long packed) {
        return positions.add(packed);
    }

    public boolean remove(long x, long y, long z) {
        return positions.remove(PositionPack.pack(x, y, z));
    }

    public boolean contains(long x, long y, long z) {
        return positions.contains(PositionPack.pack(x, y, z));
    }

    public boolean containsPacked(long packed) {
        return positions.contains(packed);
    }

    public int size() {
        return positions.size();
    }

    public boolean isEmpty() {
        return positions.isEmpty();
    }

    /** All packed positions (immutable snapshot). */
    public Set<Long> packedPositions() {
        return Set.copyOf(positions);
    }
}
