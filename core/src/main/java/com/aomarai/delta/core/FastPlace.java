package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * FastPlace hit tracking (M15, #281): remembers the last hit target so
 * rapid repeated placement reuses it; reset on dimension change.
 */
@NullMarked
public final class FastPlace {

    private long lastHit = Long.MIN_VALUE;
    private int dimensionId = 0;

    /** Record a hit; returns true when it is the same target as the previous hit. */
    public boolean recordHit(long hit) {
        boolean repeat = hit == lastHit;
        lastHit = hit;
        return repeat;
    }

    /** Reset on dimension change. */
    public void reset() {
        lastHit = Long.MIN_VALUE;
    }

    public long lastHit() {
        return lastHit;
    }

    public int dimensionId() {
        return dimensionId;
    }

    public void setDimensionId(int dimensionId) {
        if (dimensionId != this.dimensionId) {
            this.dimensionId = dimensionId;
            reset();
        }
    }
}
