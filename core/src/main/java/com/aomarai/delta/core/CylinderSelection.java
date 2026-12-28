package com.aomarai.delta.core;

import java.io.ByteArrayOutputStream;
import org.jspecify.annotations.NullMarked;

/**
 * Cylinder selection (§3.3): a solid (or hollow shell) cylinder about a
 * center block. Membership is integer-exact (§21.9): the coordinate along
 * {@code axis} must fall inside the {@code height}-block span centered on
 * the center, and the squared radial distance in the other two axes must
 * be at most {@code radius²} — hollow requires it to exceed
 * {@code (radius - 1)²} as well, so the shell is exactly one block thick.
 * Immutable; caps enforced at construction and on parse.
 */
@NullMarked
final class CylinderSelection extends Selection {

    private final long centerX;
    private final long centerY;
    private final long centerZ;
    private final int radius;
    private final int height;
    private final SelectionAxis axis;
    private final boolean hollow;

    /** Inclusive bounding box, clamped to the coordinate space. */
    private final long minX;
    private final long minY;
    private final long minZ;
    private final long maxX;
    private final long maxY;
    private final long maxZ;

    CylinderSelection(long centerX, long centerY, long centerZ,
            int radius, int height, SelectionAxis axis, boolean hollow) {
        validateCoordinate(centerX, "centerX");
        validateCoordinate(centerY, "centerY");
        validateCoordinate(centerZ, "centerZ");
        if (axis == null) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "null cylinder axis");
        }
        if (radius < 0) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "negative cylinder radius: " + radius);
        }
        if (height < 1) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "cylinder height below 1: " + height);
        }
        if (radius > MAX_AXIS_SPAN || height > MAX_AXIS_SPAN) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "cylinder radius or height exceeds cap " + MAX_AXIS_SPAN);
        }
        this.centerX = centerX;
        this.centerY = centerY;
        this.centerZ = centerZ;
        this.radius = radius;
        this.height = height;
        this.axis = axis;
        this.hollow = hollow;
        // The height span is exactly `height` blocks, centered as well as
        // possible: lo = center - (height - 1) / 2, hi = lo + height - 1.
        // The axis axis uses the height span; the radial axes use
        // center ± radius. Both are clamped to the coordinate space.
        long axisCenter = switch (axis) {
            case X -> centerX;
            case Y -> centerY;
            case Z -> centerZ;
        };
        long axisLo = Math.max(MIN_COORDINATE, axisCenter - (height - 1L) / 2);
        long axisHi = Math.min(MAX_COORDINATE, axisLo + height - 1L);
        minX = axis == SelectionAxis.X ? axisLo
                : Math.max(MIN_COORDINATE, centerX - radius);
        maxX = axis == SelectionAxis.X ? axisHi
                : Math.min(MAX_COORDINATE, centerX + radius);
        minY = axis == SelectionAxis.Y ? axisLo
                : Math.max(MIN_COORDINATE, centerY - radius);
        maxY = axis == SelectionAxis.Y ? axisHi
                : Math.min(MAX_COORDINATE, centerY + radius);
        minZ = axis == SelectionAxis.Z ? axisLo
                : Math.max(MIN_COORDINATE, centerZ - radius);
        maxZ = axis == SelectionAxis.Z ? axisHi
                : Math.min(MAX_COORDINATE, centerZ + radius);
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
        long radialSq;
        long innerSq = 0;
        switch (axis) {
            case X -> {
                radialSq = square(y - centerY) + square(z - centerZ);
                innerSq = square(Math.max(0, radius - 1));
            }
            case Y -> {
                radialSq = square(x - centerX) + square(z - centerZ);
                innerSq = square(Math.max(0, radius - 1));
            }
            default -> {
                radialSq = square(x - centerX) + square(y - centerY);
                innerSq = square(Math.max(0, radius - 1));
            }
        }
        if (radialSq > (long) radius * radius) {
            return false;
        }
        return !hollow || radialSq > innerSq;
    }

    private static long square(long v) {
        return v * v;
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
        // Closest radial point of the section box to the center.
        long dx = closestDistance(centerX, sxLo, sxHi);
        long dy = closestDistance(centerY, syLo, syHi);
        long dz = closestDistance(centerZ, szLo, szHi);
        long closestSq = switch (axis) {
            case X -> dy * dy + dz * dz;
            case Y -> dx * dx + dz * dz;
            default -> dx * dx + dy * dy;
        };
        if (closestSq > (long) radius * radius) {
            return SectionClass.OUTSIDE;
        }
        if (hollow) {
            return SectionClass.PARTIAL; // conservative: never bulk-handle a shell
        }
        // Fully inside iff the farthest radial corner is within the radius
        // and the section's axis span lies inside the height span.
        long fx = Math.max(Math.abs(centerX - sxLo), Math.abs(centerX - sxHi));
        long fy = Math.max(Math.abs(centerY - syLo), Math.abs(centerY - syHi));
        long fz = Math.max(Math.abs(centerZ - szLo), Math.abs(centerZ - szHi));
        long farthestSq = switch (axis) {
            case X -> fy * fy + fz * fz;
            case Y -> fx * fx + fz * fz;
            default -> fx * fx + fy * fy;
        };
        boolean axisCovered = switch (axis) {
            case X -> sxLo >= minX && sxHi <= maxX;
            case Y -> syLo >= minY && syHi <= maxY;
            default -> szLo >= minZ && szHi <= maxZ;
        };
        if (axisCovered && farthestSq <= (long) radius * radius) {
            return SectionClass.INSIDE;
        }
        return SectionClass.PARTIAL;
    }

    private static long closestDistance(long center, long lo, long hi) {
        if (center < lo) {
            return lo - center;
        }
        if (center > hi) {
            return center - hi;
        }
        return 0;
    }

    @Override
    void writeBody(ByteArrayOutputStream out) {
        FormatIO.writeVarint(out, TYPE_CYLINDER);
        FormatIO.writeSignedLongVarint(out, centerX);
        FormatIO.writeSignedLongVarint(out, centerY);
        FormatIO.writeSignedLongVarint(out, centerZ);
        FormatIO.writeVarint(out, radius);
        FormatIO.writeVarint(out, height);
        FormatIO.writeVarint(out, axis.ordinal());
        FormatIO.writeVarint(out, hollow ? 1 : 0);
    }

    static CylinderSelection readBody(FormatIO.Cursor c) {
        return new CylinderSelection(
                c.readSignedLongVarint(),
                c.readSignedLongVarint(),
                c.readSignedLongVarint(),
                c.readVarint(),
                c.readVarint(),
                SelectionAxis.fromOrdinal(c.readVarint()),
                c.readVarint() != 0);
    }
}
