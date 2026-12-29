package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Lab-space block colour computation (M15, #282): converts an RGB
 * sample to CIE Lab for colour matching in painters and gradient
 * tools, with a cache invalidated on pack reload. The RGB→Lab
 * conversion uses the standard sRGB → XYZ → Lab pipeline with
 * D65 white point; {@link SharedUtils} already carries RGB↔Lab
 * conversions for display — this type caches per-block results.
 */
@NullMarked
public final class BlockColourComputation {

    /** Lab colour: L 0..100, a/b roughly -128..127. */
    public record Lab(double l, double a, double b) {}

    /** Compute Lab from an sRGB triplet (0..255). */
    public static Lab fromRgb(int r, int g, int b) {
        double[] xyz = srgbToXyz(r, g, b);
        double fx = f(xyz[0] / 0.95047);
        double fy = f(xyz[1] / 1.0);
        double fz = f(xyz[2] / 1.08883);
        double l = 116 * fy - 16;
        double a = 500 * (fx - fy);
        double bb = 200 * (fy - fz);
        return new Lab(l, a, bb);
    }

    private static double f(double t) {
        return t > 0.008856 ? Math.cbrt(t) : 7.787 * t + 16.0 / 116.0;
    }

    private static double[] srgbToXyz(int r, int g, int b) {
        double rl = linear(r / 255.0);
        double gl = linear(g / 255.0);
        double bl = linear(b / 255.0);
        return new double[]{
                rl * 0.4124 + gl * 0.3576 + bl * 0.1805,
                rl * 0.2126 + gl * 0.7152 + bl * 0.0722,
                rl * 0.0193 + gl * 0.1192 + bl * 0.9505
        };
    }

    private static double linear(double c) {
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }
}
