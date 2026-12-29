package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * ArcballCamera (M15, #281): orbit camera math — yaw, pitch, and radius
 * around a target, converted to a camera position. Pure math.
 */
@NullMarked
public final class ArcballCamera {

    private double yaw;
    private double pitch;
    private double radius;
    private long targetX;
    private long targetY;
    private long targetZ;

    public void setTarget(long x, long y, long z) {
        targetX = x;
        targetY = y;
        targetZ = z;
    }

    public void orbit(double deltaYaw, double deltaPitch) {
        yaw += deltaYaw;
        pitch = Math.max(-Math.PI / 2, Math.min(Math.PI / 2, pitch + deltaPitch));
    }

    public void setRadius(double radius) {
        this.radius = Math.max(0.1, radius);
    }

    /** Camera position for the current orbit state. */
    public double[] position() {
        double cx = targetX + radius * Math.cos(pitch) * Math.cos(yaw);
        double cy = targetY + radius * Math.sin(pitch);
        double cz = targetZ + radius * Math.cos(pitch) * Math.sin(yaw);
        return new double[]{cx, cy, cz};
    }

    public double yaw() {
        return yaw;
    }

    public double pitch() {
        return pitch;
    }

    public double radius() {
        return radius;
    }
}
