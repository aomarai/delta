package com.aomarai.delta.client.ui.tool;

import com.aomarai.delta.core.Selection;
import com.aomarai.delta.core.SelectionAxis;
import java.util.Objects;

/**
 * The select tool's shape settings (#216, §3.3, §32.6): which shape a
 * drag produces, its default radius/height, the extrusion axis, the
 * hollow (stroke-only) flag and the polygon side count. Pure: no
 * Minecraft types, no bootstrap.
 *
 * <p>A drag sets the primary radius (distance from the first pick to
 * the release pick); the panel values are the defaults a bare click
 * uses. {@code height <= 0} means "auto": {@code 2 * radius + 1} for
 * cylinders and polygon prisms; for ellipsoids the height is the
 * vertical radius (x/z take {@code radius}).
 */
public record ShapeSettings(Shape shape, int radius, int height,
        SelectionAxis axis, boolean hollow, int sides) {

    /** The shape a drag produces. */
    public enum Shape {
        BOX,
        SPHERE,
        CYLINDER,
        ELLIPSOID,
        POLYGON_PRISM
    }

    /** Defaults: box, radius 3, auto height, Y axis, solid, hexagon. */
    public static final ShapeSettings DEFAULT = new ShapeSettings(
            Shape.BOX, 3, 0, SelectionAxis.Y, false, 6);

    public ShapeSettings {
        Objects.requireNonNull(shape, "shape");
        Objects.requireNonNull(axis, "axis");
        if (radius < 0) {
            throw new IllegalArgumentException("radius must be >= 0: " + radius);
        }
        if (height < 0) {
            throw new IllegalArgumentException("height must be >= 0: " + height);
        }
        if (sides < 3) {
            throw new IllegalArgumentException("sides must be >= 3: " + sides);
        }
    }

    /**
     * Builds the selection centered on {@code (cx, cy, cz)} with the
     * given drag radius (a non-positive drag radius falls back to the
     * panel default). BOX is the two-corner flow and has no
     * {@code toSelection} form — callers route BOX through
     * {@link SelectionState#addCornerPair}.
     */
    public Selection toSelection(long cx, long cy, long cz, int dragRadius) {
        int r = dragRadius > 0 ? dragRadius : radius;
        return switch (shape) {
            case SPHERE -> Selection.sphere(cx, cy, cz, r);
            case CYLINDER -> Selection.cylinder(cx, cy, cz, r,
                    height > 0 ? height : 2 * r + 1, axis, hollow);
            case ELLIPSOID -> Selection.ellipsoid(cx, cy, cz, r,
                    height > 0 ? height : r, r, hollow);
            case POLYGON_PRISM -> {
                long axisCenter = switch (axis) {
                    case X -> cx;
                    case Y -> cy;
                    case Z -> cz;
                };
                yield Selection.polygonPrism(regularPolygon(cx, cy, cz, r),
                        axis, axisCenter, height > 0 ? height : 2 * r + 1, hollow);
            }
            default -> throw new IllegalStateException(
                    "BOX uses the two-corner flow, not toSelection");
        };
    }

    /**
     * A regular {@code sides}-gon of {@code radius} centered on the
     * center block, in radial-axis order (X-axis → (Y, Z); Y-axis →
     * (X, Z); Z-axis → (X, Y)). Vertex coordinates are rounded to
     * block integers; the core predicate stays integer-exact.
     */
    private long[][] regularPolygon(long cx, long cy, long cz, int radius) {
        long[][] vertices = new long[sides][2];
        for (int i = 0; i < sides; i++) {
            double angle = 2.0 * Math.PI * i / sides;
            long d1 = Math.round(radius * Math.cos(angle));
            long d2 = Math.round(radius * Math.sin(angle));
            vertices[i] = switch (axis) {
                case X -> new long[] {cy + d1, cz + d2};
                case Y -> new long[] {cx + d1, cz + d2};
                case Z -> new long[] {cx + d1, cy + d2};
            };
        }
        return vertices;
    }
}
