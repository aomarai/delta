package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * 3D rasterization (M10, #225): dominant-axis line stepping and
 * axis-aligned box fill. A line steps along the dominant axis and
 * rounds the perpendicular coordinates — exact for axis-aligned and
 * diagonal lines, and the standard 3D Bresenham fallback for
 * degenerate (single-point) segments.
 */
@NullMarked
public final class Rasterization3D {

    /** Consumer for 3D cell coordinates. */
    @FunctionalInterface
    public interface CellConsumer {
        void accept(long x, long y, long z);
    }

    private Rasterization3D() {}

    /** Rasterize the inclusive line segment from (x0,y0,z0) to (x1,y1,z1). */
    public static void line(long x0, long y0, long z0, long x1, long y1, long z1,
            CellConsumer out) {
        long dx = x1 - x0;
        long dy = y1 - y0;
        long dz = z1 - z0;
        long adx = Math.abs(dx);
        long ady = Math.abs(dy);
        long adz = Math.abs(dz);
        if (adx >= ady && adx >= adz) {
            // X dominant.
            if (adx == 0) {
                out.accept(x0, y0, z0);
                return;
            }
            long step = dx > 0 ? 1 : -1;
            for (long x = x0; x != x1 + step; x += step) {
                long t = Math.abs(x - x0);
                long y = y0 + Math.round((double) dy * t / adx);
                long z = z0 + Math.round((double) dz * t / adx);
                out.accept(x, y, z);
            }
        } else if (ady >= adz) {
            // Y dominant.
            if (ady == 0) {
                out.accept(x0, y0, z0);
                return;
            }
            long step = dy > 0 ? 1 : -1;
            for (long y = y0; y != y1 + step; y += step) {
                long t = Math.abs(y - y0);
                long x = x0 + Math.round((double) dx * t / ady);
                long z = z0 + Math.round((double) dz * t / ady);
                out.accept(x, y, z);
            }
        } else {
            // Z dominant.
            if (adz == 0) {
                out.accept(x0, y0, z0);
                return;
            }
            long step = dz > 0 ? 1 : -1;
            for (long z = z0; z != z1 + step; z += step) {
                long t = Math.abs(z - z0);
                long x = x0 + Math.round((double) dx * t / adz);
                long y = y0 + Math.round((double) dy * t / adz);
                out.accept(x, y, z);
            }
        }
    }

    /** Fill the inclusive axis-aligned box. */
    public static void fillBox(long minX, long minY, long minZ,
            long maxX, long maxY, long maxZ, CellConsumer out) {
        for (long x = Math.min(minX, maxX); x <= Math.max(minX, maxX); x++) {
            for (long y = Math.min(minY, maxY); y <= Math.max(minY, maxY); y++) {
                for (long z = Math.min(minZ, maxZ); z <= Math.max(minZ, maxZ); z++) {
                    out.accept(x, y, z);
                }
            }
        }
    }
}
