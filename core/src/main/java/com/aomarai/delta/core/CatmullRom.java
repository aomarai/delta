package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Catmull-Rom splines (M12, #236): smooth paths through control
 * points, with easing curves for the sampling parameter.
 */
@NullMarked
public final class CatmullRom {

    private CatmullRom() {}

    /** Easing curves over t in [0, 1]. */
    public enum Easing {
        LINEAR,
        SMOOTHSTEP,
        EASE_IN,
        EASE_OUT,
        EASE_IN_OUT
    }

    /** Evaluate the easing at t. */
    public static double ease(Easing easing, double t) {
        return switch (easing) {
            case LINEAR -> t;
            case SMOOTHSTEP -> t * t * (3 - 2 * t);
            case EASE_IN -> t * t;
            case EASE_OUT -> 1 - (1 - t) * (1 - t);
            case EASE_IN_OUT -> t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2;
        };
    }

    /**
     * Evaluate the Catmull-Rom spline at segment {@code segment}
     * (0-based between control points) and local t in [0, 1].
     * {@code points} needs at least 2 control points; endpoints are
     * duplicated for the boundary segments.
     */
    public static double[] evaluate(double[][] points, int segment, double t) {
        int n = points.length;
        if (n < 2) {
            throw new IllegalArgumentException("need >= 2 control points");
        }
        int seg = Math.max(0, Math.min(segment, n - 2));
        double[] p0 = points[Math.max(0, seg - 1)];
        double[] p1 = points[seg];
        double[] p2 = points[seg + 1];
        double[] p3 = points[Math.min(n - 1, seg + 2)];
        double[] out = new double[p1.length];
        for (int i = 0; i < p1.length; i++) {
            out[i] = 0.5 * ((2 * p1[i])
                    + (-p0[i] + p2[i]) * t
                    + (2 * p0[i] - 5 * p1[i] + 4 * p2[i] - p3[i]) * t * t
                    + (-p0[i] + 3 * p1[i] - 3 * p2[i] + p3[i]) * t * t * t);
        }
        return out;
    }

    /** Sample the whole path at {@code samplesPerSegment} steps. */
    public static java.util.List<double[]> sample(double[][] points, int samplesPerSegment,
            Easing easing) {
        java.util.List<double[]> out = new java.util.ArrayList<>();
        for (int seg = 0; seg < points.length - 1; seg++) {
            for (int i = 0; i < samplesPerSegment; i++) {
                double t = ease(easing, (double) i / samplesPerSegment);
                out.add(evaluate(points, seg, t));
            }
        }
        out.add(points[points.length - 1].clone());
        return out;
    }
}
