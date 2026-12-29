package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Bezier curve evaluation for the path tool (M15, #284): cubic Bezier
 * over four control points, sampled at {@code t} in [0, 1].
 */
@NullMarked
public final class BezierOperator {

    private BezierOperator() {}

    /** Evaluate a cubic Bezier at {@code t}. */
    public static long[] evaluate(long[] p0, long[] p1, long[] p2, long[] p3, double t) {
        double u = 1.0 - t;
        double a = u * u * u;
        double b = 3 * u * u * t;
        double c = 3 * u * t * t;
        double d = t * t * t;
        return new long[]{
                Math.round(a * p0[0] + b * p1[0] + c * p2[0] + d * p3[0]),
                Math.round(a * p0[1] + b * p1[1] + c * p2[1] + d * p3[1]),
                Math.round(a * p0[2] + b * p1[2] + c * p2[2] + d * p3[2])
        };
    }
}
