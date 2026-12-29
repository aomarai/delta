package com.aomarai.delta.client.edit.gizmo;

import java.util.Optional;
import org.jspecify.annotations.NullMarked;

/**
 * Pure gizmo drag math (M10, #226): ray-line closest points, ray-plane
 * intersection, angle unwrapping and snap, and handle scaling. No
 * Minecraft types — unit-testable headless.
 */
@NullMarked
public final class GizmoMath {

    private GizmoMath() {}

    /**
     * Closest points between a ray and a line. Returns the point on
     * the line and the point on the ray (in that order), or empty
     * when the two are parallel.
     */
    public static Optional<GizmoVec[]> rayLineClosestPoints(
            GizmoVec rayOrigin, GizmoVec rayDirection,
            GizmoVec lineOrigin, GizmoVec lineDirection) {
        GizmoVec a = rayDirection.normalized();
        GizmoVec b = lineDirection.normalized();
        GizmoVec w0 = rayOrigin.sub(lineOrigin);
        double aDotB = a.dot(b);
        double aDotW0 = a.dot(w0);
        double bDotW0 = b.dot(w0);
        double denom = 1.0 - aDotB * aDotB;
        if (Math.abs(denom) < 1e-12) {
            return Optional.empty();
        }
        double t = (aDotB * bDotW0 - aDotW0) / denom;
        double s = (bDotW0 - aDotB * aDotW0) / denom;
        return Optional.of(new GizmoVec[]{
                lineOrigin.add(b.scale(s)),
                rayOrigin.add(a.scale(t))});
    }

    /**
     * Intersect a ray with a plane through {@code planePoint} with
     * normal {@code planeNormal}. Empty when parallel or behind the
     * ray origin.
     */
    public static Optional<GizmoVec> rayPlaneIntersection(
            GizmoVec rayOrigin, GizmoVec rayDirection,
            GizmoVec planePoint, GizmoVec planeNormal) {
        double denom = rayDirection.dot(planeNormal);
        if (Math.abs(denom) < 1e-12) {
            return Optional.empty();
        }
        double t = planePoint.sub(rayOrigin).dot(planeNormal) / denom;
        if (t < 0) {
            return Optional.empty();
        }
        return Optional.of(rayOrigin.add(rayDirection.scale(t)));
    }

    /**
     * Unwrap an angle to the branch closest to {@code reference}
     * (within ±π). Used for rotation drags so the angle never jumps
     * by a full turn.
     */
    public static double unwrapAngle(double angle, double reference) {
        double delta = angle - reference;
        double turns = Math.round(delta / (2.0 * Math.PI));
        return angle - turns * 2.0 * Math.PI;
    }

    /** Snap an angle to the nearest multiple of π/2 (quarter turn). */
    public static double snapToQuarterTurn(double angle) {
        return Math.round(angle / (Math.PI / 2.0)) * (Math.PI / 2.0);
    }

    /** True when the angle is within ε of a quarter turn (snap window). */
    public static boolean nearQuarterTurn(double angle, double epsilon) {
        double snapped = snapToQuarterTurn(angle);
        return Math.abs(angle - snapped) <= epsilon;
    }

    /**
     * Handle length for a gizmo at the given camera distance: handles
     * grow with distance so they stay clickable, floored by
     * {@code minVisualScale}.
     */
    public static double handleScale(double distance, double minVisualScale) {
        return Math.max(distance, minVisualScale) / 20.0;
    }
}
