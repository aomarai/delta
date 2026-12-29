package com.aomarai.delta.client.edit.gizmo;

import org.jspecify.annotations.NullMarked;

/**
 * A gizmo drag target (M10, #226). The gizmo owns the hover/drag
 * state; the target carries the parameters a drag needs. Subclasses
 * capture what each drag mode must remember:
 *
 * <ul>
 *   <li>{@link Move1D} — origin, drag vector, clicked axis.</li>
 *   <li>{@link Move2D} — origin, drag axis (plane drag).</li>
 *   <li>{@link Move3D} — drag distance from the origin.</li>
 *   <li>{@link Rotate} — axis, start angle, first-time flag.</li>
 *   <li>{@link Scale1D} — vector, clicked length, clicked axis.</li>
 * </ul>
 */
@NullMarked
public abstract sealed class GizmoTarget
        permits GizmoTarget.Move1D, GizmoTarget.Move2D, GizmoTarget.Move3D,
                GizmoTarget.Rotate, GizmoTarget.Scale1D {

    /** Move along one axis. */
    public static final class Move1D extends GizmoTarget {
        public final GizmoVec origin;
        public final GizmoVec vector;
        public final int axis; // 0=X, 1=Y, 2=Z

        public Move1D(GizmoVec origin, GizmoVec vector, int axis) {
            this.origin = origin;
            this.vector = vector;
            this.axis = axis;
        }
    }

    /** Move in a plane perpendicular to an axis. */
    public static final class Move2D extends GizmoTarget {
        public final GizmoVec origin;
        public final int axis; // normal of the drag plane

        public Move2D(GizmoVec origin, int axis) {
            this.origin = origin;
            this.axis = axis;
        }
    }

    /** Free move by distance from the origin. */
    public static final class Move3D extends GizmoTarget {
        public final GizmoVec origin;
        public double distance;

        public Move3D(GizmoVec origin) {
            this.origin = origin;
        }
    }

    /** Rotate around an axis. */
    public static final class Rotate extends GizmoTarget {
        public final GizmoVec origin;
        public final GizmoVec axis;
        public double startAngle;
        public boolean firstTime = true;

        public Rotate(GizmoVec origin, GizmoVec axis) {
            this.origin = origin;
            this.axis = axis;
        }
    }

    /** Scale along one axis. */
    public static final class Scale1D extends GizmoTarget {
        public final GizmoVec origin;
        public final GizmoVec vector;
        public final double clickedLength;
        public final int axis;

        public Scale1D(GizmoVec origin, GizmoVec vector, double clickedLength, int axis) {
            this.origin = origin;
            this.vector = vector;
            this.clickedLength = clickedLength;
            this.axis = axis;
        }
    }
}
