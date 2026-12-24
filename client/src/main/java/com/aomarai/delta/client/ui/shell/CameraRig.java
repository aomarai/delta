package com.aomarai.delta.client.ui.shell;

/**
 * The free-camera math of #202 (ADR-24 revisit): orbit around a
 * pivot, WASD flight, FOV zoom and ground-plane pan, PURE (no MC
 * types) so the geometry is unit-testable without bootstrapping
 * Minecraft. The game-facing layer ({@code EditorShellScreen})
 * reads the live yaw/pitch/position from the player, hands the
 * results here, and applies the returned vectors.
 *
 * <p>Convention (MC yaw/pitch): yaw 0 faces +Z (south), the look
 * vector is {@code (-sin(yaw)·cos(pitch), -sin(pitch),
 * cos(yaw)·cos(pitch))}. Orbit pitch is positive when the camera
 * sits ABOVE the pivot (looking down at it). All angles in degrees.
 */
public final class CameraRig {

    /** FOV floor/ceiling for the C+wheel zoom (#202). */
    public static final int FOV_MIN = 30;
    public static final int FOV_MAX = 110;
    /** Orbit radius floor/ceiling (blocks). */
    public static final double DIST_MIN = 2.0;
    public static final double DIST_MAX = 64.0;
    /** Orbit pitch clamp: never exactly overhead/underneath. */
    public static final double PITCH_LIMIT = 89.0;
    /** Ground-plane pan per drag pixel (blocks). */
    public static final double PAN_PER_PX = 0.05;

    private CameraRig() {}

    /** Clamp a FOV value into {@link #FOV_MIN}..{@link #FOV_MAX}. */
    public static int clampFov(int fov) {
        return Math.max(FOV_MIN, Math.min(FOV_MAX, fov));
    }

    /** Clamp an orbit radius into {@link #DIST_MIN}..{@link #DIST_MAX}. */
    public static double clampDistance(double distance) {
        return Math.max(DIST_MIN, Math.min(DIST_MAX, distance));
    }

    /** Clamp an orbit pitch into ±{@link #PITCH_LIMIT}. */
    public static double clampPitch(double pitchDeg) {
        return Math.max(-PITCH_LIMIT, Math.min(PITCH_LIMIT, pitchDeg));
    }

    /**
     * The camera position orbiting {@code pivot} at {@code distance}:
     * {@code yawDeg} around the pivot, {@code pitchDeg} above it.
     *
     * @return {@code {x, y, z}} of the camera (the player body)
     */
    public static double[] orbitPosition(double px, double py, double pz,
            double yawDeg, double pitchDeg, double distance) {
        double yaw = Math.toRadians(yawDeg);
        double pitch = Math.toRadians(pitchDeg);
        double horiz = distance * Math.cos(pitch);
        return new double[] {
                px + horiz * Math.sin(yaw),
                py + distance * Math.sin(pitch),
                pz + horiz * Math.cos(yaw)};
    }

    /**
     * The yaw/pitch that looks from {@code eye} at {@code pivot}
     * (MC convention, so the player can be aimed by setting its
     * rotation to the result).
     *
     * @return {@code {yawDeg, pitchDeg}}
     */
    public static double[] lookAt(double ex, double ey, double ez,
            double px, double py, double pz) {
        double dx = px - ex;
        double dy = py - ey;
        double dz = pz - ez;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-9) {
            return new double[] {0.0, 0.0};
        }
        double yaw = Math.toDegrees(Math.atan2(-dx, dz));
        double pitch = Math.toDegrees(Math.asin(-dy / len));
        return new double[] {yaw, pitch};
    }

    /**
     * The unit look vector for a yaw/pitch (MC convention): forward
     * for W/S, and the basis for the strafe axis.
     */
    public static double[] forwardVector(double yawDeg, double pitchDeg) {
        double yaw = Math.toRadians(yawDeg);
        double pitch = Math.toRadians(pitchDeg);
        return new double[] {
                -Math.sin(yaw) * Math.cos(pitch),
                -Math.sin(pitch),
                Math.cos(yaw) * Math.cos(pitch)};
    }

    /**
     * The WASD flight velocity: W/S along the full look vector,
     * A/D along the ground-plane right axis, Space/Shift vertical.
     * Magnitude {@code speed} (the granted flight speed), zero when
     * no key is held.
     *
     * @return {@code {vx, vy, vz}}
     */
    public static double[] movementVelocity(double yawDeg, double pitchDeg,
            boolean forward, boolean back, boolean left, boolean right,
            boolean up, boolean down, double speed) {
        double[] fwd = forwardVector(yawDeg, pitchDeg);
        double yaw = Math.toRadians(yawDeg);
        // Ground-plane right axis: (-cos(yaw), 0, -sin(yaw)).
        double rx = -Math.cos(yaw);
        double rz = -Math.sin(yaw);
        double fx = (forward ? 1.0 : 0.0) - (back ? 1.0 : 0.0);
        double sx = (right ? 1.0 : 0.0) - (left ? 1.0 : 0.0);
        double vy = (up ? 1.0 : 0.0) - (down ? 1.0 : 0.0);
        double vx = fwd[0] * fx + rx * sx;
        double vz = fwd[2] * fx + rz * sx;
        double len = Math.sqrt(vx * vx + vy * vy + vz * vz);
        if (len < 1e-9) {
            return new double[] {0.0, 0.0, 0.0};
        }
        double scale = speed / len;
        return new double[] {vx * scale, vy * scale, vz * scale};
    }

    /**
     * Pan the pivot in the ground plane by a drag delta: rightward
     * drag moves the pivot along the right axis, downward drag moves
     * it along the ground-forward axis.
     *
     * @return {@code {x, y, z}} of the new pivot (y unchanged)
     */
    public static double[] panPivot(double px, double py, double pz,
            double yawDeg, double dxPx, double dyPx) {
        double yaw = Math.toRadians(yawDeg);
        double rx = -Math.cos(yaw);
        double rz = -Math.sin(yaw);
        double fx = -Math.sin(yaw);
        double fz = Math.cos(yaw);
        double k = PAN_PER_PX;
        return new double[] {
                px + (rx * dxPx - fx * dyPx) * k,
                py,
                pz + (rz * dxPx - fz * dyPx) * k};
    }
}
