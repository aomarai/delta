package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Deterministic noise (M12, #234): seeded value noise with smooth
 * interpolation, and 3D variants. Pure functions of (x, y, z, seed)
 * — no state, reproducible across client and server. #249 extends
 * this with simplex, domain warp, and voronoi.
 */
@NullMarked
public final class Noise {

    private Noise() {}

    /** Hash a lattice point to a deterministic value in [0, 1). */
    public static double hash(int x, int y, int z, long seed) {
        long h = seed ^ (x * 0x9E3779B97F4A7C15L)
                ^ (y * 0xC2B2AE3D27D4EB4FL)
                ^ (z * 0x165667B19E3779F9L);
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        return (h >>> 11) / (double) (1L << 53);
    }

    private static double fade(double t) {
        return t * t * (3 - 2 * t);
    }

    /** 2D value noise in [0, 1). */
    public static double noise2(double x, double y, long seed) {
        int xi = (int) Math.floor(x);
        int yi = (int) Math.floor(y);
        double xf = x - xi;
        double yf = y - yi;
        double a = hash(xi, yi, 0, seed);
        double b = hash(xi + 1, yi, 0, seed);
        double c = hash(xi, yi + 1, 0, seed);
        double d = hash(xi + 1, yi + 1, 0, seed);
        double u = fade(xf);
        double v = fade(yf);
        return a + (b - a) * u + (c - a) * v + (a - b - c + d) * u * v;
    }

    /** 3D value noise in [0, 1). */
    public static double noise3(double x, double y, double z, long seed) {
        int xi = (int) Math.floor(x);
        int yi = (int) Math.floor(y);
        int zi = (int) Math.floor(z);
        double xf = x - xi;
        double yf = y - yi;
        double zf = z - zi;
        double c000 = hash(xi, yi, zi, seed);
        double c100 = hash(xi + 1, yi, zi, seed);
        double c010 = hash(xi, yi + 1, zi, seed);
        double c110 = hash(xi + 1, yi + 1, zi, seed);
        double c001 = hash(xi, yi, zi + 1, seed);
        double c101 = hash(xi + 1, yi, zi + 1, seed);
        double c011 = hash(xi, yi + 1, zi + 1, seed);
        double c111 = hash(xi + 1, yi + 1, zi + 1, seed);
        double u = fade(xf);
        double v = fade(yf);
        double w = fade(zf);
        double x00 = c000 + (c100 - c000) * u;
        double x10 = c010 + (c110 - c010) * u;
        double x01 = c001 + (c101 - c001) * u;
        double x11 = c011 + (c111 - c011) * u;
        double y0 = x00 + (x10 - x00) * v;
        double y1 = x01 + (x11 - x01) * v;
        return y0 + (y1 - y0) * w;
    }

    /** Fractal Brownian motion over {@code octaves}. */
    public static double fbm(double x, double y, double z, long seed, int octaves) {
        double sum = 0;
        double amp = 1;
        double freq = 1;
        double norm = 0;
        for (int i = 0; i < octaves; i++) {
            sum += amp * noise3(x * freq, y * freq, z * freq, seed + i * 1013);
            norm += amp;
            amp *= 0.5;
            freq *= 2;
        }
        return sum / norm;
    }
}
