package com.aomarai.delta.core;

import java.io.ByteArrayOutputStream;
import org.jspecify.annotations.NullMarked;

/**
 * Ellipsoid selection (§3.3): a solid (or hollow shell) ellipsoid about a
 * center block. Membership is integer-exact (§21.9) via cross-multiplication:
 * <pre>
 * dx²·ry²·rz² + dy²·rx²·rz² + dz²·rx²·ry² ≤ rx²·ry²·rz²
 * </pre>
 * — no floating point, no division. Overflow safety: the volume cap
 * {@link #MAX_SELECTION_VOLUME} bounds {@code rx·ry·rz ≤ 2^25} (since
 * {@code (2rx+1)(2ry+1)(2rz+1) ≤ 2^28}), so every cross product stays
 * below {@code 2^50} and fits a long. Hollow requires the point to be
 * inside the outer ellipsoid and outside the inner one (radii minus 1,
 * clamped at 0), giving a one-block shell. Immutable; caps enforced at
 * construction and on parse.
 */
@NullMarked
final class EllipsoidSelection extends Selection {

    private final long centerX;
    private final long centerY;
    private final long centerZ;
    private final int radiusX;
    private final int radiusY;
    private final int radiusZ;
    private final boolean hollow;

    /** Inclusive bounding box, clamped to the coordinate space. */
    private final long minX;
    private final long minY;
    private final long minZ;
    private final long maxX;
    private final long maxY;
    private final long maxZ;

    EllipsoidSelection(long centerX, long centerY, long centerZ,
            int radiusX, int radiusY, int radiusZ, boolean hollow) {
        validateCoordinate(centerX, "centerX");
        validateCoordinate(centerY, "centerY");
        validateCoordinate(centerZ, "centerZ");
        if (radiusX < 0 || radiusY < 0 || radiusZ < 0) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "negative ellipsoid radius");
        }
        if (radiusX > MAX_AXIS_SPAN || radiusY > MAX_AXIS_SPAN
                || radiusZ > MAX_AXIS_SPAN) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "ellipsoid radius exceeds cap " + MAX_AXIS_SPAN);
        }
        this.centerX = centerX;
        this.centerY = centerY;
        this.centerZ = centerZ;
        this.radiusX = radiusX;
        this.radiusY = radiusY;
        this.radiusZ = radiusZ;
        this.hollow = hollow;
        minX = Math.max(MIN_COORDINATE, centerX - radiusX);
        minY = Math.max(MIN_COORDINATE, centerY - radiusY);
        minZ = Math.max(MIN_COORDINATE, centerZ - radiusZ);
        maxX = Math.min(MAX_COORDINATE, centerX + radiusX);
        maxY = Math.min(MAX_COORDINATE, centerY + radiusY);
        maxZ = Math.min(MAX_COORDINATE, centerZ + radiusZ);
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
        if (!inside(x, y, z, radiusX, radiusY, radiusZ)) {
            return false;
        }
        return !hollow || !inside(x, y, z,
                Math.max(0, radiusX - 1), Math.max(0, radiusY - 1),
                Math.max(0, radiusZ - 1));
    }

    private boolean inside(long x, long y, long z, int rx, int ry, int rz) {
        long dx = x - centerX;
        long dy = y - centerY;
        long dz = z - centerZ;
        // |d| <= r per axis (range check above), so each product is
        // bounded by rx²·ry²·rz² < 2^50 — no overflow.
        long lhs = dx * dx * (long) ry * ry * (long) rz * rz
                + dy * dy * (long) rx * rx * (long) rz * rz
                + dz * dz * (long) rx * rx * (long) ry * ry;
        return lhs <= (long) rx * rx * (long) ry * ry * (long) rz * rz;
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
        // Minimum-distance point of the section box from the center.
        long cx = closest(centerX, sxLo, sxHi);
        long cy = closest(centerY, syLo, syHi);
        long cz = closest(centerZ, szLo, szHi);
        if (!inside(cx, cy, cz, radiusX, radiusY, radiusZ)) {
            return SectionClass.OUTSIDE;
        }
        if (hollow) {
            return SectionClass.PARTIAL; // conservative: never bulk-handle a shell
        }
        // Fully inside iff the farthest corner (max per-axis |d|) is inside.
        long fx = Math.max(Math.abs(centerX - sxLo), Math.abs(centerX - sxHi));
        long fy = Math.max(Math.abs(centerY - syLo), Math.abs(centerY - syHi));
        long fz = Math.max(Math.abs(centerZ - szLo), Math.abs(centerZ - szHi));
        if (fx <= radiusX && fy <= radiusY && fz <= radiusZ
                && inside(centerX + fx, centerY + fy, centerZ + fz,
                        radiusX, radiusY, radiusZ)) {
            return SectionClass.INSIDE;
        }
        return SectionClass.PARTIAL;
    }

    private static long closest(long center, long lo, long hi) {
        if (center < lo) {
            return lo;
        }
        if (center > hi) {
            return hi;
        }
        return center;
    }

    @Override
    void writeBody(ByteArrayOutputStream out) {
        FormatIO.writeVarint(out, TYPE_ELLIPSOID);
        FormatIO.writeSignedLongVarint(out, centerX);
        FormatIO.writeSignedLongVarint(out, centerY);
        FormatIO.writeSignedLongVarint(out, centerZ);
        FormatIO.writeVarint(out, radiusX);
        FormatIO.writeVarint(out, radiusY);
        FormatIO.writeVarint(out, radiusZ);
        FormatIO.writeVarint(out, hollow ? 1 : 0);
    }

    static EllipsoidSelection readBody(FormatIO.Cursor c) {
        return new EllipsoidSelection(
                c.readSignedLongVarint(),
                c.readSignedLongVarint(),
                c.readSignedLongVarint(),
                c.readVarint(),
                c.readVarint(),
                c.readVarint(),
                c.readVarint() != 0);
    }
}
