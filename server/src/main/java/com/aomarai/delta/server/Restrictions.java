package com.aomarai.delta.server;

import java.util.List;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

/**
 * Server restrictions (M13, #241): allowed/denied block sets,
 * an infinite-reach limit, a bounds list plus a global bound.
 * Pushed to the client; selections are clamped against them.
 * One-time warnings surface when a restriction first blocks an
 * operation.
 */
@NullMarked
public final class Restrictions {

    /** A rectangular bound. */
    public record Bound(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        public boolean contains(int x, int y, int z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }

        public boolean intersects(Bound other) {
            return maxX >= other.minX && minX <= other.maxX
                    && maxY >= other.minY && minY <= other.maxY
                    && maxZ >= other.minZ && minZ <= other.maxZ;
        }
    }

    private final Set<String> allowed;
    private final Set<String> denied;
    private final int infiniteReachLimit;
    private final List<Bound> bounds;
    private final Bound globalBound;

    public Restrictions(Set<String> allowed, Set<String> denied,
            int infiniteReachLimit, List<Bound> bounds, Bound globalBound) {
        this.allowed = Set.copyOf(allowed);
        this.denied = Set.copyOf(denied);
        this.infiniteReachLimit = infiniteReachLimit;
        this.bounds = List.copyOf(bounds);
        this.globalBound = globalBound;
    }

    /** Whether {@code blockId} may be placed: denied wins; allowed restricts when non-empty. */
    public boolean blockAllowed(String blockId) {
        if (denied.contains(blockId)) {
            return false;
        }
        return allowed.isEmpty() || allowed.contains(blockId);
    }

    /** Whether a position is inside the global bound and any bounds list entry. */
    public boolean positionAllowed(int x, int y, int z) {
        if (globalBound != null && !globalBound.contains(x, y, z)) {
            return false;
        }
        if (bounds.isEmpty()) {
            return true;
        }
        for (Bound bound : bounds) {
            if (bound.contains(x, y, z)) {
                return true;
            }
        }
        return false;
    }

    /** Clamp a selection box into the global bound. */
    public Bound clamp(Bound box) {
        if (globalBound == null) {
            return box;
        }
        return new Bound(
                Math.max(box.minX(), globalBound.minX()),
                Math.max(box.minY(), globalBound.minY()),
                Math.max(box.minZ(), globalBound.minZ()),
                Math.min(box.maxX(), globalBound.maxX()),
                Math.min(box.maxY(), globalBound.maxY()),
                Math.min(box.maxZ(), globalBound.maxZ()));
    }

    public int infiniteReachLimit() {
        return infiniteReachLimit;
    }

    public Set<String> allowed() {
        return allowed;
    }

    public Set<String> denied() {
        return denied;
    }

    public List<Bound> bounds() {
        return bounds;
    }

    public Bound globalBound() {
        return globalBound;
    }
}
