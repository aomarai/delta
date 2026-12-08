package com.aomarai.delta.core;

import java.io.ByteArrayOutputStream;
import org.jspecify.annotations.NullMarked;

/**
 * Axis-aligned box selection (§3.3): membership is the inclusive bounding
 * box. Immutable; caps enforced at construction and on parse.
 */
@NullMarked
final class BoxSelection extends Selection {

    private final long minX;
    private final long minY;
    private final long minZ;
    private final long maxX;
    private final long maxY;
    private final long maxZ;

    BoxSelection(long minX, long minY, long minZ, long maxX, long maxY, long maxZ) {
        validateCoordinate(minX, "minX");
        validateCoordinate(minY, "minY");
        validateCoordinate(minZ, "minZ");
        validateCoordinate(maxX, "maxX");
        validateCoordinate(maxY, "maxY");
        validateCoordinate(maxZ, "maxZ");
        if (minX > maxX || minY > maxY || minZ > maxZ) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "min coordinate exceeds max coordinate");
        }
        long spanX = maxX - minX;
        long spanY = maxY - minY;
        long spanZ = maxZ - minZ;
        if (spanX > MAX_AXIS_SPAN || spanY > MAX_AXIS_SPAN || spanZ > MAX_AXIS_SPAN) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "axis span exceeds cap " + MAX_AXIS_SPAN);
        }
        validateVolume(spanX + 1, spanY + 1, spanZ + 1);
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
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
        return x >= minX && x <= maxX
                && y >= minY && y <= maxY
                && z >= minZ && z <= maxZ;
    }

    /** Exact box classification: corner comparisons only, no arithmetic risk. */
    @Override
    public SectionClass classifySection(long sectionX, long sectionY,
            long sectionZ) {
        if (sectionX < MIN_SECTION || sectionX > MAX_SECTION
                || sectionY < MIN_SECTION || sectionY > MAX_SECTION
                || sectionZ < MIN_SECTION || sectionZ > MAX_SECTION) {
            return SectionClass.OUTSIDE;
        }
        long sxLo = sectionX << 4;
        long sxHi = sxLo + 15;
        long syLo = sectionY << 4;
        long syHi = syLo + 15;
        long szLo = sectionZ << 4;
        long szHi = szLo + 15;
        if (sxHi < minX || sxLo > maxX
                || syHi < minY || syLo > maxY
                || szHi < minZ || szLo > maxZ) {
            return SectionClass.OUTSIDE;
        }
        if (sxLo >= minX && sxHi <= maxX
                && syLo >= minY && syHi <= maxY
                && szLo >= minZ && szHi <= maxZ) {
            return SectionClass.INSIDE;
        }
        return SectionClass.PARTIAL;
    }

    @Override
    void writeBody(ByteArrayOutputStream out) {
        FormatIO.writeVarint(out, TYPE_BOX);
        FormatIO.writeSignedLongVarint(out, minX);
        FormatIO.writeSignedLongVarint(out, minY);
        FormatIO.writeSignedLongVarint(out, minZ);
        FormatIO.writeSignedLongVarint(out, maxX);
        FormatIO.writeSignedLongVarint(out, maxY);
        FormatIO.writeSignedLongVarint(out, maxZ);
    }

    static BoxSelection readBody(FormatIO.Cursor c) {
        return new BoxSelection(
                c.readSignedLongVarint(),
                c.readSignedLongVarint(),
                c.readSignedLongVarint(),
                c.readSignedLongVarint(),
                c.readSignedLongVarint(),
                c.readSignedLongVarint());
    }
}
