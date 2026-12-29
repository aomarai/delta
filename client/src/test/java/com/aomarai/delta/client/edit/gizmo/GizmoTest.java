package com.aomarai.delta.client.edit.gizmo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The gizmo primitive contract (#226): ray/plane math, angle
 * unwrapping and snapping, handle scaling, hover priority, and
 * drag guards.
 */
class GizmoTest {

    @Test
    void rayLineClosestPointsFindsPerpendicularFoot() {
        // Ray along +Z from origin; line along X at z=5.
        var closest = GizmoMath.rayLineClosestPoints(
                new GizmoVec(0, 0, 0), GizmoVec.Z,
                new GizmoVec(0, 0, 5), GizmoVec.X);
        assertTrue(closest.isPresent());
        GizmoVec onLine = closest.get()[0];
        GizmoVec onRay = closest.get()[1];
        assertEquals(0.0, onLine.x(), 1e-9);
        assertEquals(5.0, onLine.z(), 1e-9);
        assertEquals(5.0, onRay.z(), 1e-9);
    }

    @Test
    void rayLineParallelIsEmpty() {
        var closest = GizmoMath.rayLineClosestPoints(
                new GizmoVec(0, 0, 0), GizmoVec.X,
                new GizmoVec(0, 1, 0), GizmoVec.X);
        assertTrue(closest.isEmpty());
    }

    @Test
    void rayPlaneIntersectionHitsAndMisses() {
        var hit = GizmoMath.rayPlaneIntersection(
                new GizmoVec(0, 0, 0), GizmoVec.Z,
                new GizmoVec(0, 0, 5), GizmoVec.Z);
        assertTrue(hit.isPresent());
        assertEquals(5.0, hit.get().z(), 1e-9);
        // Plane behind the ray.
        var miss = GizmoMath.rayPlaneIntersection(
                new GizmoVec(0, 0, 0), GizmoVec.Z,
                new GizmoVec(0, 0, -5), GizmoVec.Z);
        assertTrue(miss.isEmpty());
    }

    @Test
    void unwrapAngleStaysWithinPi() {
        assertEquals(0.0, GizmoMath.unwrapAngle(2.0 * Math.PI, 0.0), 1e-9);
        assertEquals(-Math.PI / 2, GizmoMath.unwrapAngle(3.0 * Math.PI / 2, 0.0), 1e-9);
        assertEquals(Math.PI / 2, GizmoMath.unwrapAngle(Math.PI / 2, Math.PI / 2), 1e-9);
    }

    @Test
    void quarterTurnSnap() {
        assertEquals(Math.PI / 2, GizmoMath.snapToQuarterTurn(Math.PI / 2 + 0.1), 1e-9);
        assertTrue(GizmoMath.nearQuarterTurn(Math.PI / 2 + 0.05, 0.1));
        assertFalse(GizmoMath.nearQuarterTurn(Math.PI / 4, 0.1));
    }

    @Test
    void handleScaleGrowsWithDistance() {
        assertEquals(1.0, GizmoMath.handleScale(20.0, 1.0), 1e-9);
        assertEquals(2.0, GizmoMath.handleScale(40.0, 1.0), 1e-9);
        assertEquals(0.5, GizmoMath.handleScale(5.0, 10.0), 1e-9); // floored by minVisualScale
    }

    @Test
    void hoverPriorityIsCenterScalePlaneRotate() {
        assertEquals(Gizmo.Hover.CENTER, Gizmo.pickHover(true, true, true, true));
        assertEquals(Gizmo.Hover.SCALE, Gizmo.pickHover(false, true, true, true));
        assertEquals(Gizmo.Hover.PLANE, Gizmo.pickHover(false, false, true, true));
        assertEquals(Gizmo.Hover.ROTATE, Gizmo.pickHover(false, false, false, true));
        assertEquals(Gizmo.Hover.NONE, Gizmo.pickHover(false, false, false, false));
    }

    @Test
    void dragMove1DMeasuresAlongAxis() {
        Gizmo gizmo = new Gizmo(new GizmoTarget.Move1D(
                new GizmoVec(0, 0, 0), GizmoVec.X, 0));
        // Ray from (0, 2, 0) looking down -Y passes over the X axis at x=3.
        var offset = gizmo.dragMove1D(new GizmoVec(3, 2, 0), new GizmoVec(0, -1, 0));
        assertTrue(offset.isPresent());
        assertEquals(3.0, offset.get(), 1e-9);
    }

    @Test
    void dragRotateReturnsAngle() {
        Gizmo gizmo = new Gizmo(new GizmoTarget.Rotate(new GizmoVec(0, 0, 0), GizmoVec.Y));
        // Ray descending onto the XZ plane at (1, 0, 1): 45° from +X.
        var angle = gizmo.dragRotate(new GizmoVec(1, 5, 1), new GizmoVec(0, -1, 0),
                GizmoVec.Y, 0.05);
        assertTrue(angle.isPresent());
        assertEquals(Math.PI / 4, Math.abs(angle.get()), 1e-9);
    }

    @Test
    void popGuardsWhileGrabbed() {
        Gizmo gizmo = new Gizmo(new GizmoTarget.Rotate(new GizmoVec(0, 0, 0), GizmoVec.Y));
        assertTrue(gizmo.popRotation());
        gizmo.grab();
        assertFalse(gizmo.popRotation());
        gizmo.release();
        assertTrue(gizmo.popRotation());
    }

    @Test
    void renderPositionInterpolates() {
        Gizmo gizmo = new Gizmo(new GizmoTarget.Move3D(new GizmoVec(0, 0, 0)));
        gizmo.update(new GizmoVec(10, 0, 0), 0.02); // t = 1.0 at 50/s
        assertEquals(10.0, gizmo.renderPosition().x(), 1e-9);
        gizmo.update(new GizmoVec(20, 0, 0), 0.01); // t = 0.5
        assertEquals(15.0, gizmo.renderPosition().x(), 1e-9);
    }
}
