package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * BuildSymmetry (M15, #281): mirror a placement across a plane defined
 * by an axis and anchor coordinate.
 */
@NullMarked
public final class BuildSymmetry {

    private final int axis;
    private final long anchor;

    public BuildSymmetry(int axis, long anchor) {
        if (axis < 0 || axis > 2) {
            throw new IllegalArgumentException("axis must be 0 (x), 1 (y), or 2 (z)");
        }
        this.axis = axis;
        this.anchor = anchor;
    }

    /** Mirror a coordinate across the plane; returns {@code [x, y, z]}. */
    public long[] mirror(long x, long y, long z) {
        long mirrored = 2 * anchor - (axis == 0 ? x : axis == 1 ? y : z);
        return axis == 0 ? new long[]{mirrored, y, z} : axis == 1 ? new long[]{x, mirrored, z} : new long[]{x, y, mirrored};
    }

    public int axis() {
        return axis;
    }

    public long anchor() {
        return anchor;
    }
}
