package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Ruler (M12, #233): measure between two block positions —
 * Euclidean distance and per-axis deltas (Manhattan).
 */
@NullMarked
public final class Ruler {

    private Ruler() {}

    /** A measurement between two points. */
    public record Measurement(double euclidean, int dx, int dy, int dz,
            int manhattan) {}

    public static Measurement measure(int x1, int y1, int z1,
            int x2, int y2, int z2) {
        int dx = x2 - x1;
        int dy = y2 - y1;
        int dz = z2 - z1;
        double euclidean = Math.sqrt((double) dx * dx + (double) dy * dy + (double) dz * dz);
        int manhattan = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
        return new Measurement(euclidean, dx, dy, dz, manhattan);
    }
}
