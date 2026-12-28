package com.aomarai.delta.core;

import java.io.ByteArrayOutputStream;
import org.jspecify.annotations.NullMarked;

/**
 * Polygonal-prism selection (§3.3): a simple polygon extruded along one
 * axis by {@code height}. The polygon is given as integer vertices in
 * the two radial axes (order: X-axis → (Y, Z); Y-axis → (X, Z);
 * Z-axis → (X, Y)); the axis span is exactly {@code height} blocks
 * centered on {@code axisCenter}, as with {@link CylinderSelection}.
 * Membership is integer-exact (§21.9): an even-odd ray cast against the
 * polygon, plus the axis range. Hollow requires the point to be more
 * than one block from every polygon edge — integer-exact via
 * {@code |cross| > edgeLength} per edge (line distance ≤ segment
 * distance, so the shell is never thinner than one block). Immutable;
 * caps enforced at construction and on parse.
 */
@NullMarked
final class PolygonPrismSelection extends Selection {

    /**
     * Vertex cap (§20.1: hostile input is rejected before allocation):
     * the lasso/polygon UI draws at most a few hundred points; 1024 is
     * a generous ceiling that keeps parse allocation bounded.
     */
    static final int MAX_VERTICES = 1024;

    private final long[][] vertices; // pairs in radial-axis order
    private final SelectionAxis axis;
    private final long axisCenter;
    private final int height;
    private final boolean hollow;

    /** Inclusive bounding box, clamped to the coordinate space. */
    private final long minX;
    private final long minY;
    private final long minZ;
    private final long maxX;
    private final long maxY;
    private final long maxZ;

    PolygonPrismSelection(long[][] vertices, SelectionAxis axis,
            long axisCenter, int height, boolean hollow) {
        if (axis == null) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "null prism axis");
        }
        if (vertices == null || vertices.length < 3) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "polygon needs at least 3 vertices");
        }
        if (vertices.length > MAX_VERTICES) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "polygon vertex count exceeds cap " + MAX_VERTICES);
        }
        validateCoordinate(axisCenter, "axisCenter");
        if (height < 1) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "prism height below 1: " + height);
        }
        if (height > MAX_AXIS_SPAN) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "prism height exceeds cap " + MAX_AXIS_SPAN);
        }
        long radial1Min = Long.MAX_VALUE;
        long radial1Max = Long.MIN_VALUE;
        long radial2Min = Long.MAX_VALUE;
        long radial2Max = Long.MIN_VALUE;
        long[][] copy = new long[vertices.length][2];
        for (int i = 0; i < vertices.length; i++) {
            long[] v = vertices[i];
            if (v == null || v.length != 2) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "polygon vertex must be a coordinate pair");
            }
            validateCoordinate(v[0], "vertex radial1");
            validateCoordinate(v[1], "vertex radial2");
            // No duplicate consecutive vertices (the closing edge counts).
            long[] prev = vertices[(i + vertices.length - 1) % vertices.length];
            if (prev != null && prev.length == 2
                    && prev[0] == v[0] && prev[1] == v[1]) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "duplicate consecutive polygon vertex");
            }
            copy[i][0] = v[0];
            copy[i][1] = v[1];
            radial1Min = Math.min(radial1Min, v[0]);
            radial1Max = Math.max(radial1Max, v[0]);
            radial2Min = Math.min(radial2Min, v[1]);
            radial2Max = Math.max(radial2Max, v[1]);
        }
        if (radial1Max - radial1Min > MAX_AXIS_SPAN
                || radial2Max - radial2Min > MAX_AXIS_SPAN) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "polygon span exceeds cap " + MAX_AXIS_SPAN);
        }
        this.vertices = copy;
        this.axis = axis;
        this.axisCenter = axisCenter;
        this.height = height;
        this.hollow = hollow;
        long axisLo = Math.max(MIN_COORDINATE, axisCenter - (height - 1L) / 2);
        long axisHi = Math.min(MAX_COORDINATE, axisLo + height - 1L);
        // Radial bounds are the vertex extents; the axis bound is the span.
        long[] radialMin = {radial1Min, radial2Min};
        long[] radialMax = {radial1Max, radial2Max};
        long[] boundMin = new long[3];
        long[] boundMax = new long[3];
        int ai = switch (axis) {
            case X -> 0;
            case Y -> 1;
            default -> 2;
        };
        int[] radialIdx = switch (axis) {
            case X -> new int[] {1, 2}; // radial axes (Y, Z)
            case Y -> new int[] {0, 2}; // (X, Z)
            default -> new int[] {0, 1}; // (X, Y)
        };
        boundMin[ai] = axisLo;
        boundMax[ai] = axisHi;
        boundMin[radialIdx[0]] = radialMin[0];
        boundMax[radialIdx[0]] = radialMax[0];
        boundMin[radialIdx[1]] = radialMin[1];
        boundMax[radialIdx[1]] = radialMax[1];
        minX = Math.max(MIN_COORDINATE, boundMin[0]);
        minY = Math.max(MIN_COORDINATE, boundMin[1]);
        minZ = Math.max(MIN_COORDINATE, boundMin[2]);
        maxX = Math.min(MAX_COORDINATE, boundMax[0]);
        maxY = Math.min(MAX_COORDINATE, boundMax[1]);
        maxZ = Math.min(MAX_COORDINATE, boundMax[2]);
        validateVolume(maxX - minX + 1, maxY - minY + 1, maxZ - minZ + 1);
    }

    @Override
    public long minX() {
        return minX;
    }

    @Override
    public long minY() {
        return minY;
    }

    @Override
    public long minZ() {
        return minZ;
    }

    @Override
    public long maxX() {
        return maxX;
    }

    @Override
    public long maxY() {
        return maxY;
    }

    @Override
    public long maxZ() {
        return maxZ;
    }

    @Override
    public boolean contains(long x, long y, long z) {
        // Range checks first so the subtractions below cannot overflow.
        if (x < minX || x > maxX || y < minY || y > maxY || z < minZ || z > maxZ) {
            return false;
        }
        long axisCoord = switch (axis) {
            case X -> x;
            case Y -> y;
            default -> z;
        };
        long axisLo = Math.max(MIN_COORDINATE, axisCenter - (height - 1L) / 2);
        if (axisCoord < axisLo || axisCoord > axisLo + height - 1L) {
            return false;
        }
        long r1 = switch (axis) {
            case X -> y;
            case Y -> x;
            default -> x;
        };
        long r2 = switch (axis) {
            case X -> z;
            case Y -> z;
            default -> y;
        };
        if (!insidePolygon(r1, r2)) {
            return false;
        }
        return !hollow || farFromEdges(r1, r2);
    }

    /** True when (r1, r2) lies inside the polygon (even-odd, half-open). */
    private boolean insidePolygon(long r1, long r2) {
        boolean inside = false;
        for (int i = 0; i < vertices.length; i++) {
            long x1 = vertices[i][0];
            long y1 = vertices[i][1];
            long x2 = vertices[(i + 1) % vertices.length][0];
            long y2 = vertices[(i + 1) % vertices.length][1];
            if ((y1 > r2) != (y2 > r2)) {
                long dy = y2 - y1;
                long lhs = (r1 - x1) * dy;
                long rhs = (r2 - y1) * (x2 - x1);
                // r1 < x1 + (r2 - y1) * (x2 - x1) / dy, sign-corrected.
                if (dy > 0 ? lhs < rhs : lhs > rhs) {
                    inside = !inside;
                }
            }
        }
        return inside;
    }

    /**
     * True when the point's distance to every polygon edge line exceeds
     * one block: {@code |cross| > |dx| + |dy|} per edge. The Manhattan
     * sum is ≥ the euclidean length, so this is conservative — the
     * shell is never thinner than one block.
     */
    private boolean farFromEdges(long r1, long r2) {
        for (int i = 0; i < vertices.length; i++) {
            long x1 = vertices[i][0];
            long y1 = vertices[i][1];
            long x2 = vertices[(i + 1) % vertices.length][0];
            long y2 = vertices[(i + 1) % vertices.length][1];
            long dx = x2 - x1;
            long dy = y2 - y1;
            long cross = Math.abs((r1 - x1) * dy - (r2 - y1) * dx);
            if (cross <= Math.abs(dx) + Math.abs(dy)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public SectionClass classifySection(long sectionX, long sectionY,
            long sectionZ) {
        if (sectionOutOfRange(sectionX, sectionY, sectionZ)) {
            return SectionClass.OUTSIDE;
        }
        long sxLo = sectionX << 4;
        long syLo = sectionY << 4;
        long szLo = sectionZ << 4;
        long sxHi = sxLo + 15;
        long syHi = syLo + 15;
        long szHi = szLo + 15;
        if (sxHi < minX || sxLo > maxX
                || syHi < minY || syLo > maxY
                || szHi < minZ || szLo > maxZ) {
            return SectionClass.OUTSIDE;
        }
        if (hollow) {
            return SectionClass.PARTIAL; // conservative: never bulk-handle a shell
        }
        // Fully inside iff all eight section corners are members.
        for (int corner = 0; corner < 8; corner++) {
            long x = (corner & 1) == 0 ? sxLo : sxHi;
            long y = (corner & 2) == 0 ? syLo : syHi;
            long z = (corner & 4) == 0 ? szLo : szHi;
            if (!contains(x, y, z)) {
                return SectionClass.PARTIAL;
            }
        }
        return SectionClass.INSIDE;
    }

    @Override
    void writeBody(ByteArrayOutputStream out) {
        FormatIO.writeVarint(out, TYPE_POLYGON_PRISM);
        FormatIO.writeVarint(out, axis.ordinal());
        FormatIO.writeSignedLongVarint(out, axisCenter);
        FormatIO.writeVarint(out, height);
        FormatIO.writeVarint(out, hollow ? 1 : 0);
        FormatIO.writeVarint(out, vertices.length);
        for (long[] v : vertices) {
            FormatIO.writeSignedLongVarint(out, v[0]);
            FormatIO.writeSignedLongVarint(out, v[1]);
        }
    }

    static PolygonPrismSelection readBody(FormatIO.Cursor c) {
        SelectionAxis axis = SelectionAxis.fromOrdinal(c.readVarint());
        long axisCenter = c.readSignedLongVarint();
        int height = c.readVarint();
        boolean hollow = c.readVarint() != 0;
        int count = c.readVarint();
        if (count < 3 || count > MAX_VERTICES) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "polygon vertex count out of range: " + count);
        }
        long[][] vertices = new long[count][2];
        for (int i = 0; i < count; i++) {
            vertices[i][0] = c.readSignedLongVarint();
            vertices[i][1] = c.readSignedLongVarint();
        }
        return new PolygonPrismSelection(vertices, axis, axisCenter, height, hollow);
    }
}
