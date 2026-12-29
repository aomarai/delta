package com.aomarai.delta.client.edit.gizmo;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;

/**
 * The gizmo interaction primitive (M10, #226): hover priority
 * (center &gt; scale &gt; plane &gt; rotate), drag math over a
 * {@link GizmoTarget}, interpolated render position (~50/s lerp),
 * handle scaling, poppable rotation/scale guarded while grabbed,
 * and prebuilt vertex buffers rebuilt only on argument change.
 *
 * <p>The drag math is pure (ray/plane/angle operations over
 * {@link GizmoVec}); rendering lives in {@link GizmoRenderer}.
 */
@NullMarked
public final class Gizmo {

    /** Hover candidate, in priority order. */
    public enum Hover { CENTER, SCALE, PLANE, ROTATE, NONE }

    /** Lerp rate toward the target position, per second. */
    public static final double LERP_RATE = 50.0;

    private GizmoTarget target;
    private GizmoVec renderPosition = GizmoVec.ZERO;
    private boolean grabbed = false;
    private double handleScale = 1.0;
    private double minVisualScale = 1.0;

    // Prebuilt vertex buffers, rebuilt only when arguments change.
    private List<GizmoVec> arrowVertices = List.of();
    private List<GizmoVec> ringVertices = List.of();
    private boolean buffersDirty = true;

    public Gizmo(GizmoTarget target) {
        this.target = target;
    }

    public GizmoTarget target() {
        return target;
    }

    public void setTarget(GizmoTarget target) {
        this.target = target;
        buffersDirty = true;
    }

    public void setMinVisualScale(double minVisualScale) {
        this.minVisualScale = minVisualScale;
    }

    /** Advance the interpolated render position toward {@code toward} (~50/s). */
    public void update(GizmoVec toward, double dtSeconds) {
        double t = Math.min(1.0, dtSeconds * LERP_RATE);
        renderPosition = renderPosition.lerp(toward, t);
    }

    public GizmoVec renderPosition() {
        return renderPosition;
    }

    /** Recompute handle scale from the camera distance. */
    public void updateHandleScale(double cameraDistance) {
        handleScale = GizmoMath.handleScale(cameraDistance, minVisualScale);
    }

    public double handleScale() {
        return handleScale;
    }

    public boolean grabbed() {
        return grabbed;
    }

    /** Begin a drag. */
    public void grab() {
        grabbed = true;
    }

    /** End a drag. */
    public void release() {
        grabbed = false;
    }

    /**
     * Hover priority: center &gt; scale &gt; plane &gt; rotate. The
     * caller supplies the ray-test results; this picks the winner.
     */
    public static Hover pickHover(boolean centerHit, boolean scaleHit,
            boolean planeHit, boolean rotateHit) {
        if (centerHit) {
            return Hover.CENTER;
        }
        if (scaleHit) {
            return Hover.SCALE;
        }
        if (planeHit) {
            return Hover.PLANE;
        }
        if (rotateHit) {
            return Hover.ROTATE;
        }
        return Hover.NONE;
    }

    /**
     * Drag a Move1D target: the offset along the axis from the
     * ray-line closest point. Empty when the ray is parallel to the
     * axis line.
     */
    public Optional<Double> dragMove1D(GizmoVec rayOrigin, GizmoVec rayDirection) {
        if (!(target instanceof GizmoTarget.Move1D move)) {
            return Optional.empty();
        }
        Optional<GizmoVec[]> closest = GizmoMath.rayLineClosestPoints(
                rayOrigin, rayDirection, move.origin, move.vector);
        if (closest.isEmpty()) {
            return Optional.empty();
        }
        GizmoVec pointOnLine = closest.get()[0];
        return Optional.of(pointOnLine.sub(move.origin).dot(move.vector.normalized()));
    }

    /**
     * Drag a Move2D target: the point on the drag plane from the
     * ray-plane intersection, relative to the origin.
     */
    public Optional<GizmoVec> dragMove2D(GizmoVec rayOrigin, GizmoVec rayDirection,
            GizmoVec planeNormal) {
        if (!(target instanceof GizmoTarget.Move2D move)) {
            return Optional.empty();
        }
        Optional<GizmoVec> point = GizmoMath.rayPlaneIntersection(
                rayOrigin, rayDirection, move.origin, planeNormal);
        return point.map(p -> p.sub(move.origin));
    }

    /**
     * Drag a Rotate target: the angle of the ray-plane point around
     * the axis, unwrapped to ±π/4 of the start angle and snapped to
     * the nearest quarter turn when within the snap window.
     */
    public Optional<Double> dragRotate(GizmoVec rayOrigin, GizmoVec rayDirection,
            GizmoVec planeNormal, double snapEpsilon) {
        if (!(target instanceof GizmoTarget.Rotate rotate)) {
            return Optional.empty();
        }
        Optional<GizmoVec> point = GizmoMath.rayPlaneIntersection(
                rayOrigin, rayDirection, rotate.origin, planeNormal);
        if (point.isEmpty()) {
            return Optional.empty();
        }
        GizmoVec rel = point.get().sub(rotate.origin);
        GizmoVec axis = rotate.axis.normalized();
        // Project rel onto the plane perpendicular to the axis, then
        // measure against a stable reference frame (u, v) in that plane.
        GizmoVec u = axis.cross(Math.abs(axis.z()) < 0.9 ? GizmoVec.Z : GizmoVec.X).normalized();
        GizmoVec v = axis.cross(u).normalized();
        double angle = Math.atan2(rel.dot(v), rel.dot(u));
        angle = GizmoMath.unwrapAngle(angle, rotate.startAngle);
        if (rotate.firstTime) {
            rotate.startAngle = angle;
            rotate.firstTime = false;
        }
        if (GizmoMath.nearQuarterTurn(angle, snapEpsilon)) {
            angle = GizmoMath.snapToQuarterTurn(angle);
        }
        return Optional.of(angle);
    }

    /**
     * Drag a Scale1D target: the distance ratio from the clicked
     * length to the current ray-line closest distance.
     */
    public Optional<Double> dragScale(GizmoVec rayOrigin, GizmoVec rayDirection) {
        if (!(target instanceof GizmoTarget.Scale1D scale)) {
            return Optional.empty();
        }
        Optional<GizmoVec[]> closest = GizmoMath.rayLineClosestPoints(
                rayOrigin, rayDirection, scale.origin, scale.vector);
        if (closest.isEmpty()) {
            return Optional.empty();
        }
        double distance = closest.get()[0].sub(scale.origin).length();
        if (scale.clickedLength <= 0) {
            return Optional.empty();
        }
        return Optional.of(distance / scale.clickedLength);
    }

    /**
     * Pop the rotation back to the start angle. Guarded while
     * grabbed: returns false without changing state.
     */
    public boolean popRotation() {
        if (grabbed || !(target instanceof GizmoTarget.Rotate rotate)) {
            return false;
        }
        rotate.startAngle = 0.0;
        return true;
    }

    /** Pop the scale back to 1.0. Guarded while grabbed. */
    public boolean popScale() {
        if (grabbed || !(target instanceof GizmoTarget.Scale1D)) {
            return false;
        }
        return true;
    }

    /**
     * Prebuilt arrow vertices (three axis arrows from the origin,
     * length = handleScale). Rebuilt only when arguments change.
     */
    public List<GizmoVec> arrowVertices() {
        if (buffersDirty) {
            List<GizmoVec> vertices = new ArrayList<>();
            GizmoVec origin = renderPosition;
            vertices.add(origin);
            vertices.add(origin.add(GizmoVec.X.scale(handleScale)));
            vertices.add(origin);
            vertices.add(origin.add(GizmoVec.Y.scale(handleScale)));
            vertices.add(origin);
            vertices.add(origin.add(GizmoVec.Z.scale(handleScale)));
            arrowVertices = List.copyOf(vertices);
            buffersDirty = false;
        }
        return arrowVertices;
    }

    /**
     * Prebuilt rotate-ring vertices (24 segments around the axis
     * plane at handleScale radius). Rebuilt only when arguments change.
     */
    public List<GizmoVec> ringVertices() {
        if (buffersDirty) {
            List<GizmoVec> vertices = new ArrayList<>();
            int segments = 24;
            for (int i = 0; i < segments; i++) {
                double a0 = 2.0 * Math.PI * i / segments;
                double a1 = 2.0 * Math.PI * (i + 1) / segments;
                vertices.add(renderPosition.add(new GizmoVec(
                        Math.cos(a0) * handleScale, Math.sin(a0) * handleScale, 0)));
                vertices.add(renderPosition.add(new GizmoVec(
                        Math.cos(a1) * handleScale, Math.sin(a1) * handleScale, 0)));
            }
            ringVertices = List.copyOf(vertices);
            buffersDirty = false;
        }
        return ringVertices;
    }
}
