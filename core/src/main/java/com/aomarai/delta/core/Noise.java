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

    /** 2D simplex noise, seeded and deterministic. */
    public static double simplex2(double x, double y, long seed) {
        double skew = x * 0.8660254037844386 + y * 0.7071067811865476;
        int i = (int) Math.floor(skew);
        int j = (int) Math.floor(x - skew);
        double xi = i - 0.5 * (i + j);
        double yi = j - 0.5 * (i + j);
        double x0 = x - xi;
        double y0 = y - yi;
        double x1, y1, x2, y2;
        if (x0 > y0) {
            x1 = x0 - 1.0 + 0.5;
            y1 = y0 - 0.5;
            x2 = x0 - 0.5;
            y2 = y0 - 1.0 + 0.5;
        } else {
            x1 = x0 - 0.5;
            y1 = y0 - 1.0 + 0.5;
            x2 = x0 - 1.0 + 0.5;
            y2 = y0 - 0.5;
        }
        double t0 = 0.5 - x0 * x0 - y0 * y0;
        double t1 = 0.5 - x1 * x1 - y1 * y1;
        double t2 = 0.5 - x2 * x2 - y2 * y2;
        double n = 0.0;
        if (t0 > 0) {
            n += 70.0 * t0 * t0 * t0 * grad(i, j, seed, x0, y0);
        }
        if (t1 > 0) {
            n += 70.0 * t1 * t1 * t1 * grad(i + 1, j, seed, x1, y1);
        }
        if (t2 > 0) {
            n += 70.0 * t2 * t2 * t2 * grad(i, j + 1, seed, x2, y2);
        }
        return n * 0.5 + 0.5;
    }

    private static double grad(int i, int j, long seed, double x, double y) {
        int h = (int) (hash(i, j, 0, seed) * 8.0);
        double gx = (h & 1) == 0 ? 1.0 : -1.0;
        double gy = (h & 2) == 0 ? 1.0 : -1.0;
        return gx * x + gy * y;
    }

    /** Worley noise: distance to the nearest feature point. */
    public static double worley(double x, double y, long seed) {
        int ix = (int) Math.floor(x);
        int iy = (int) Math.floor(y);
        double best = Double.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                double px = ix + dx + hash01(ix + dx, iy + dy, seed);
                double py = iy + dy + hash01(ix + dx, iy + dy, seed + 1);
                double d = Math.hypot(x - px, y - py);
                if (d < best) {
                    best = d;
                }
            }
        }
        return Math.min(1.0, best);
    }

    /** Voronoi edge distance: nearest minus second-nearest. */
    public static double voronoiEdges(double x, double y, long seed) {
        int ix = (int) Math.floor(x);
        int iy = (int) Math.floor(y);
        double first = Double.MAX_VALUE;
        double second = Double.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                double px = ix + dx + hash01(ix + dx, iy + dy, seed);
                double py = iy + dy + hash01(ix + dx, iy + dy, seed + 1);
                double d = Math.hypot(x - px, y - py);
                if (d < first) {
                    second = first;
                    first = d;
                } else if (d < second) {
                    second = d;
                }
            }
        }
        return second - first;
    }

    /** Domain warp: warp the input coordinates by noise before sampling. */
    public static double domainWarp(double x, double y, long seed, double strength) {
        double wx = x + strength * (noise2(x * 0.5, y * 0.5, seed) - 0.5);
        double wy = y + strength * (noise2(x * 0.5, y * 0.5, seed + 1) - 0.5);
        return noise2(wx, wy, seed + 2);
    }

    /** Metaball field: inverse-square falloff summed over points. */
    public static double metaball(double x, double y, double[][] points, double radius) {
        double sum = 0.0;
        for (double[] p : points) {
            double d = Math.hypot(x - p[0], y - p[1]);
            if (d < radius) {
                sum += radius * radius / (d * d + 0.0001);
            }
        }
        return sum;
    }

    private static double hash01(long x, long y, long seed) {
        return hash((int) x, (int) y, 0, seed);
    }
}
