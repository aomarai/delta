package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Flight speed adjustment (M15, #287): the editor's fly-speed control.
 * The speed is clamped to a configured maximum (origin: editor fly
 * speed cap) and steps by a fixed multiplier on each adjustment.
 */
@NullMarked
public final class FlightSpeedAdjustment {

    /** Maximum fly speed (origin: editor fly-speed cap). */
    public static final double MAX_SPEED = 20.0;

    /** Step multiplier per adjustment. */
    public static final double STEP = 1.5;

    private double speed;

    public FlightSpeedAdjustment(double initialSpeed) {
        this.speed = clamp(initialSpeed);
    }

    public double speed() {
        return speed;
    }

    public double increase() {
        speed = clamp(speed * STEP);
        return speed;
    }

    public double decrease() {
        speed = clamp(speed / STEP);
        return speed;
    }

    public static double clamp(double value) {
        return Math.min(Math.max(value, 0.05), MAX_SPEED);
    }
}
