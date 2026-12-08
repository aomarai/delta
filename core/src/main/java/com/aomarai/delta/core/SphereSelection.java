package com.aomarai.delta.core;

import java.io.ByteArrayOutputStream;
import org.jspecify.annotations.NullMarked;

/**
 * Sphere (solid ball) selection (§3.3): membership is exact integer squared
 * distance — {@code dx*dx + dy*dy + dz*dz <= radius*radius} — never floating
 * point (§21.9). Immutable; caps enforced at construction and on parse.
 *
 * <p>Section classification is exact for a ball: the closest point of the
 * section box to the center gives the minimum distance, and the farthest
 * corner gives the maximum (a norm ball's extreme points over a box are its
 * corners), so corner tests decide INSIDE/OUTSIDE without per-block work
 * (§21.1 conservative corner tests).
 */
@NullMarked
final class SphereSelection extends Selection {

    private final long centerX;
    private final long centerY;
    private final long centerZ;
    private final int radius;

    /** Inclusive bounding box, clamped to the coordinate space. */
    private final long minX;
    private final long minY;
    private final long minZ;
    private final long maxX;
    private final long maxY;
    private final long maxZ;

    SphereSelection(long centerX, long centerY, long centerZ, int radius) {
        validateCoordinate(centerX, "centerX");
        validateCoordinate(centerY, "centerY");
        validateCoordinate(centerZ, "centerZ");
        if (radius < 0) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "negative sphere radius: " + radius);
        }
        if (radius > MAX_AXIS_SPAN) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "sphere radius exceeds cap " + MAX_AXIS_SPAN);
        }
        this.centerX = centerX;
        this.centerY = centerY;
        this.centerZ = centerZ;
        this.radius = radius;
        // |center| <= 2^31 and radius <= 2^24: center +/- radius never
        // overflows a long; clamp so section ranges stay in the world space.
        minX = Math.max(MIN_COORDINATE, centerX - radius);
        minY = Math.max(MIN_COORDINATE, centerY - radius);
        minZ = Math.max(MIN_COORDINATE, centerZ - radius);
        maxX = Math.min(MAX_COORDINATE, centerX + radius);
        maxY = Math.min(MAX_COORDINATE, centerY + radius);
        maxZ = Math.min(MAX_COORDINATE, centerZ + radius);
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
        if (x < centerX - radius || x > centerX + radius
                || y < centerY - radius || y > centerY + radius
                || z < centerZ - radius || z > centerZ + radius) {
            return false;
        }
        long dx = x - centerX;
        long dy = y - centerY;
        long dz = z - centerZ;
        // Each |d| <= radius <= 2^24: squares sum within long range.
        return dx * dx + dy * dy + dz * dz <= (long) radius * radius;
    }

    @Override
    public SectionClass classifySection(long sectionX, long sectionY,
            long sectionZ) {
        if (sectionX < MIN_SECTION || sectionX > MAX_SECTION
                || sectionY < MIN_SECTION || sectionY > MAX_SECTION
                || sectionZ < MIN_SECTION || sectionZ > MAX_SECTION) {
            return SectionClass.OUTSIDE;
        }
        long r = radius;
        long r2 = r * r;
        long sxLo = sectionX << 4;
        long syLo = sectionY << 4;
        long szLo = sectionZ << 4;
        long sxHi = sxLo + 15;
        long syHi = syLo + 15;
        long szHi = szLo + 15;
        // Minimum distance per axis: closest point of the box to the center.
        long dx = closestDistance(centerX, sxLo, sxHi);
        long dy = closestDistance(centerY, syLo, syHi);
        long dz = closestDistance(centerZ, szLo, szHi);
        if (dx > r || dy > r || dz > r) {
            return SectionClass.OUTSIDE;
        }
        if (dx * dx + dy * dy + dz * dz > r2) {
            return SectionClass.OUTSIDE;
        }
        // Fully inside iff the farthest corner is within the ball.
        long fx = Math.max(Math.abs(centerX - sxLo), Math.abs(centerX - sxHi));
        long fy = Math.max(Math.abs(centerY - syLo), Math.abs(centerY - syHi));
        long fz = Math.max(Math.abs(centerZ - szLo), Math.abs(centerZ - szHi));
        if (fx > r || fy > r || fz > r) {
            return SectionClass.PARTIAL; // min distance <= r: some block is in
        }
        if (fx * fx + fy * fy + fz * fz <= r2) {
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
        FormatIO.writeVarint(out, TYPE_SPHERE);
        FormatIO.writeSignedLongVarint(out, centerX);
        FormatIO.writeSignedLongVarint(out, centerY);
        FormatIO.writeSignedLongVarint(out, centerZ);
        FormatIO.writeVarint(out, radius);
    }

    static SphereSelection readBody(FormatIO.Cursor c) {
        return new SphereSelection(
                c.readSignedLongVarint(),
                c.readSignedLongVarint(),
                c.readSignedLongVarint(),
                c.readVarint());
    }
}
