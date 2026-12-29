package com.aomarai.delta.client.edit.gizmo;

import org.jspecify.annotations.NullMarked;

/**
 * An immutable 3D vector for gizmo math (M10, #226). Deliberately
 * free of Minecraft types so the drag math is unit-testable headless.
 */
@NullMarked
public record GizmoVec(double x, double y, double z) {

    public static final GizmoVec ZERO = new GizmoVec(0, 0, 0);
    public static final GizmoVec X = new GizmoVec(1, 0, 0);
    public static final GizmoVec Y = new GizmoVec(0, 1, 0);
    public static final GizmoVec Z = new GizmoVec(0, 0, 1);

    public GizmoVec add(GizmoVec other) {
        return new GizmoVec(x + other.x, y + other.y, z + other.z);
    }

    public GizmoVec sub(GizmoVec other) {
        return new GizmoVec(x - other.x, y - other.y, z - other.z);
    }

    public GizmoVec scale(double factor) {
        return new GizmoVec(x * factor, y * factor, z * factor);
    }

    public double dot(GizmoVec other) {
        return x * other.x + y * other.y + z * other.z;
    }

    public GizmoVec cross(GizmoVec other) {
        return new GizmoVec(y * other.z - z * other.y,
                z * other.x - x * other.z,
                x * other.y - y * other.x);
    }

    public double lengthSquared() {
        return x * x + y * y + z * z;
    }

    public double length() {
        return Math.sqrt(lengthSquared());
    }

    public GizmoVec normalized() {
        double len = length();
        return len == 0 ? ZERO : scale(1.0 / len);
    }

    /** Distance to another point. */
    public double distanceTo(GizmoVec other) {
        return sub(other).length();
    }

    /** Linear interpolation toward {@code other} by {@code t} in [0, 1]. */
    public GizmoVec lerp(GizmoVec other, double t) {
        return new GizmoVec(
                x + (other.x - x) * t,
                y + (other.y - y) * t,
                z + (other.z - z) * t);
    }
}
