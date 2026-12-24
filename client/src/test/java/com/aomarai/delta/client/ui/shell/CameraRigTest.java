package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * #202 camera geometry: orbit positions, look-aim, WASD velocity and
 * pan, all pure. The acceptance regression lives here: an orbit
 * position aimed back at the pivot must look AT the pivot, and WASD
 * flies where the player looks.
 */
class CameraRigTest {

    @Test
    void clampsAreBounded() {
        assertEquals(CameraRig.FOV_MIN, CameraRig.clampFov(10));
        assertEquals(CameraRig.FOV_MAX, CameraRig.clampFov(200));
        assertEquals(70, CameraRig.clampFov(70));
        assertEquals(CameraRig.DIST_MIN, CameraRig.clampDistance(0.5));
        assertEquals(CameraRig.DIST_MAX, CameraRig.clampDistance(100.0));
        assertEquals(CameraRig.PITCH_LIMIT, CameraRig.clampPitch(120.0));
        assertEquals(-CameraRig.PITCH_LIMIT, CameraRig.clampPitch(-120.0));
    }

    @Test
    void orbitPositionCirclesThePivot() {
        // yaw 0, pitch 0: camera at +Z of the pivot.
        double[] p = CameraRig.orbitPosition(10, 64, 10, 0, 0, 8);
        assertArrayEquals(new double[] {10.0, 64.0, 18.0}, p, 1e-9);
        // yaw 90: camera at +X of the pivot.
        p = CameraRig.orbitPosition(10, 64, 10, 90, 0, 8);
        assertArrayEquals(new double[] {18.0, 64.0, 10.0}, p, 1e-9);
        // pitch 90: directly above the pivot (orbitPosition does not
        // clamp; the caller clamps via clampPitch).
        p = CameraRig.orbitPosition(10, 64, 10, 0, 90, 8);
        assertEquals(10.0, p[0], 1e-9);
        assertEquals(72.0, p[1], 1e-9);
        assertEquals(10.0, p[2], 1e-9);
    }

    @Test
    void lookAtAimsFromEyeToPivot() {
        // Eye at +Z of the pivot, looking -Z (north): yaw ±180
        // (atan2(-0.0, -8) yields -π; both are the same heading).
        double[] look = CameraRig.lookAt(10, 64, 18, 10, 64, 10);
        assertEquals(180.0, Math.abs(look[0]), 1e-9);
        assertEquals(0.0, look[1], 1e-9);
        // MC pitch: negative looking up (look y = -sin(pitch)).
        look = CameraRig.lookAt(10, 60, 10, 10, 64, 10);
        assertEquals(-90.0, look[1], 1e-9);
        // Eye above the pivot: positive pitch (looking down).
        look = CameraRig.lookAt(10, 70, 10, 10, 64, 10);
        assertEquals(90.0, look[1], 1e-9);
        // Orbit then aim: the camera at the orbit position looks at
        // the pivot it circles.
        double[] eye = CameraRig.orbitPosition(0, 64, 0, 45, 30, 12);
        look = CameraRig.lookAt(eye[0], eye[1], eye[2], 0, 64, 0);
        double[] fwd = CameraRig.forwardVector(look[0], look[1]);
        double[] toPivot = {0 - eye[0], 64 - eye[1], 0 - eye[2]};
        double len = Math.sqrt(toPivot[0] * toPivot[0]
                + toPivot[1] * toPivot[1] + toPivot[2] * toPivot[2]);
        assertEquals(toPivot[0] / len, fwd[0], 1e-9);
        assertEquals(toPivot[1] / len, fwd[1], 1e-9);
        assertEquals(toPivot[2] / len, fwd[2], 1e-9);
    }

    @Test
    void wasdFliesWhereThePlayerLooks() {
        // yaw 0 faces +Z: W moves +Z.
        double[] v = CameraRig.movementVelocity(0, 0,
                true, false, false, false, false, false, 2.0);
        assertArrayEquals(new double[] {0.0, 0.0, 2.0}, v, 1e-9);
        // D strafes right (-X when facing +Z/south).
        v = CameraRig.movementVelocity(0, 0,
                false, false, false, true, false, false, 2.0);
        assertArrayEquals(new double[] {-2.0, 0.0, 0.0}, v, 1e-9);
        // Space rises, Shift sinks.
        v = CameraRig.movementVelocity(0, 0,
                false, false, false, false, true, false, 2.0);
        assertArrayEquals(new double[] {0.0, 2.0, 0.0}, v, 1e-9);
        v = CameraRig.movementVelocity(0, 0,
                false, false, false, false, false, true, 2.0);
        assertArrayEquals(new double[] {0.0, -2.0, 0.0}, v, 1e-9);
        // Diagonal keeps the speed magnitude (normalized).
        v = CameraRig.movementVelocity(0, 0,
                true, false, false, true, false, false, 2.0);
        assertEquals(2.0, Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]),
                1e-9);
        // No keys: no velocity.
        v = CameraRig.movementVelocity(0, 0,
                false, false, false, false, false, false, 2.0);
        assertArrayEquals(new double[] {0.0, 0.0, 0.0}, v, 1e-9);
    }

    @Test
    void panMovesPivotInGroundPlane() {
        // yaw 0 faces +Z (south): right is -X, ground-forward is +Z.
        // Drag right → pivot along the right axis; drag down → pivot
        // back along ground-forward.
        double[] p = CameraRig.panPivot(10, 64, 10, 0, 10, 0);
        assertEquals(9.5, p[0], 1e-9);
        assertEquals(10.0, p[2], 1e-9);
        p = CameraRig.panPivot(10, 64, 10, 0, 0, 10);
        assertEquals(9.5, p[2], 1e-9);
        assertEquals(10.0, p[0], 1e-9);
        assertEquals(64.0, p[1], 1e-9);
    }
}
