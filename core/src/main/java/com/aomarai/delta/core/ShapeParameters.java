package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * One shape's parameters (M10, #225): kind, center, radius, height,
 * superellipse exponent, polygon sides, spiral twist, descriptor id,
 * and cutout (shell-only) mode. Field meanings per kind:
 *
 * <ul>
 *   <li>{@code radius} — the shape's main radius (for TORUS: ring
 *       radius; for TUBE: outer radius).</li>
 *   <li>{@code height} — vertical extent (cylinder, cone, pyramid,
 *       capsule, superellipse); defaults to {@code radius} when 0.</li>
 *   <li>{@code exponent} — superellipse/supersphere exponent (2 =
 *       ellipse/sphere); ignored by other kinds.</li>
 *   <li>{@code sides} — REGULAR_POLYGON side count (≥ 3).</li>
 *   <li>{@code twist} — SPIRAL turns per height unit.</li>
 *   <li>{@code cutout} — write only the shell (cells with a neighbor
 *       outside the shape).</li>
 * </ul>
 */
@NullMarked
public record ShapeParameters(ShapeKind kind, long cx, long cy, long cz,
        double radius, double height, double exponent, int sides, double twist,
        int descriptorId, boolean cutout) {

    public ShapeParameters {
        if (radius < 0) {
            throw new IllegalArgumentException("negative radius");
        }
        if (kind == ShapeKind.REGULAR_POLYGON && sides < 3) {
            throw new IllegalArgumentException("polygon needs at least 3 sides");
        }
    }

    /** Effective height: the explicit value, or the radius when unset. */
    public double effectiveHeight() {
        return height > 0 ? height : radius;
    }

    /** Convenience: a plain sphere at the center. */
    public static ShapeParameters sphere(long cx, long cy, long cz, double radius,
            int descriptorId) {
        return new ShapeParameters(ShapeKind.SPHERE, cx, cy, cz, radius, 0, 2, 0, 0,
                descriptorId, false);
    }
}
