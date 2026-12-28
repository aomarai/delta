package com.aomarai.delta.core;

import java.io.ByteArrayOutputStream;
import org.jspecify.annotations.NullMarked;

/**
 * A region selection: a bounding box plus a membership predicate — never an
 * explicit position set (§3.3). Iteration walks section by section and tests
 * the predicate; large selections stay cheap in memory.
 *
 * <p>Implementations are immutable value types with versioned serialization
 * (§20.1) so operations can be re-run from their stored descriptions.
 * Determinism rules apply: integer math only, documented stable order (§21.9).
 *
 * <p>Stable orders (§21.1):
 * <ul>
 *   <li>sections iterate by increasing y, then z, then x;</li>
 *   <li>positions within a section linearize y-major, x-minor
 *       ({@code (ly << 8) | (lz << 4) | lx}), matching the game's storage
 *       order so loops are sequential in memory.</li>
 * </ul>
 *
 * <p>Geometry caps are enforced at construction and on parse, before any
 * allocation or iteration: coordinates must be int-representable (world
 * coordinates are ints), per-axis spans and volume are capped, and sphere
 * radii are bounded so squared-distance sums never overflow (§21.9 fixed
 * arithmetic).
 */
@NullMarked
public abstract class Selection {

    /** Wire magic: {@code "DLSE"} (Delta SELection). */
    public static final int MAGIC = 0x444C5345;

    /** Wire format version (§20.11: never change a field's meaning). */
    public static final int FORMAT_VERSION = 1;

    static final int TYPE_BOX = 0;
    static final int TYPE_SPHERE = 1;
    static final int TYPE_CYLINDER = 2;
    static final int TYPE_ELLIPSOID = 3;
    static final int TYPE_POLYGON_PRISM = 4;

    /** Inclusive coordinate bounds: world coordinates are ints. */
    static final long MIN_COORDINATE = -(1L << 31);
    static final long MAX_COORDINATE = (1L << 31) - 1;

    /** Per-axis span cap; keeps squared distances within long range. */
    static final int MAX_AXIS_SPAN = 1 << 24;

    /**
     * Selection volume cap — a generous overflow/abuse guard, NOT a
     * practical size limit (#47): tens-of-millions-of-blocks schematics
     * must paste, so the old 4M value (§20.12 "a few million blocks") is
     * raised to 2^28 ≈ 268M. Overflow safety comes from the division
     * checks in {@link #validateVolume} and the per-axis span cap, not
     * from this constant; the server's admission layer keeps it
     * config-adjustable (§26.1 limits.max_selection_blocks, issue #47).
     */
    static final int MAX_SELECTION_VOLUME = 1 << 28;

    /** Section-coordinate bounds of the int-representable coordinate space. */
    static final long MIN_SECTION = Math.floorDiv(MIN_COORDINATE, 16);
    static final long MAX_SECTION = Math.floorDiv(MAX_COORDINATE, 16);

    /**
     * Shared bounds rejection for classifySection: true when any section
     * coordinate exceeds the int-representable space (§20.1 caps).
     */
    static boolean sectionOutOfRange(long sectionX, long sectionY, long sectionZ) {
        return sectionX < MIN_SECTION || sectionX > MAX_SECTION
                || sectionY < MIN_SECTION || sectionY > MAX_SECTION
                || sectionZ < MIN_SECTION || sectionZ > MAX_SECTION;
    }

    /** Per-section classification before per-block work (§21.1). */
    public enum SectionClass {
        /** No block of the section is a member. */
        OUTSIDE,
        /** Some but not all blocks are members. */
        PARTIAL,
        /** Every block of the section is a member (bulk path). */
        INSIDE
    }

    /** Callback for deterministic section iteration (§21.1 order). */
    public interface SectionVisitor {
        void visitSection(long sectionX, long sectionY, long sectionZ,
                SectionClass classification);
    }

    /** Callback for per-block iteration inside one section. */
    public interface PositionVisitor {
        void visitPosition(long x, long y, long z);
    }

    /** Axis-aligned box selection: membership is the inclusive bbox. */
    public static Selection box(long minX, long minY, long minZ,
            long maxX, long maxY, long maxZ) {
        return new BoxSelection(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /**
     * Sphere (solid ball) selection: membership is
     * {@code dx*dx + dy*dy + dz*dz <= radius*radius} about the center —
     * integer-exact, no floating point (§21.9).
     */
    public static Selection sphere(long centerX, long centerY, long centerZ,
            int radius) {
        return new SphereSelection(centerX, centerY, centerZ, radius);
    }

    /**
     * Cylinder selection (§3.3): {@code height} blocks along {@code axis}
     * centered on the center block, radial distance at most {@code radius}
     * — integer-exact, no floating point (§21.9). {@code hollow} selects
     * the one-block shell (stroke-only).
     */
    public static Selection cylinder(long centerX, long centerY, long centerZ,
            int radius, int height, SelectionAxis axis, boolean hollow) {
        return new CylinderSelection(centerX, centerY, centerZ, radius, height,
                axis, hollow);
    }

    /**
     * Ellipsoid selection (§3.3): {@code radiusX}/{@code radiusY}/
     * {@code radiusZ} about the center — integer-exact cross-multiplied
     * predicate (§21.9). {@code hollow} selects the one-block shell.
     */
    public static Selection ellipsoid(long centerX, long centerY, long centerZ,
            int radiusX, int radiusY, int radiusZ, boolean hollow) {
        return new EllipsoidSelection(centerX, centerY, centerZ,
                radiusX, radiusY, radiusZ, hollow);
    }

    /**
     * Polygonal-prism selection (§3.3): {@code vertices} as radial-axis
     * pairs (X-axis → (Y, Z); Y-axis → (X, Z); Z-axis → (X, Y)), extruded
     * {@code height} blocks along {@code axis} centered on
     * {@code axisCenter}. {@code hollow} selects the one-block shell.
     */
    public static Selection polygonPrism(long[][] vertices, SelectionAxis axis,
            long axisCenter, int height, boolean hollow) {
        return new PolygonPrismSelection(vertices, axis, axisCenter, height,
                hollow);
    }

    // --- geometry accessors (inclusive block coordinates) ---

    public abstract long minX();

    public abstract long minY();

    public abstract long minZ();

    public abstract long maxX();

    public abstract long maxY();

    public abstract long maxZ();

    /** Membership test for a block position. */
    public abstract boolean contains(long x, long y, long z);

    /** Cheap conservative test from the section's corner points (§21.1). */
    public abstract SectionClass classifySection(long sectionX, long sectionY,
            long sectionZ);

    /**
     * Conservative upper bound on the number of member blocks (§20.12: the
     * volume limit is enforced before any allocation). Exact for boxes; for
     * spheres this is the bounding-box product — a ball is always inside its
     * bbox — which is still tight enough for a cap check. Construction-time
     * validation guarantees the product fits within {@link
     * #MAX_SELECTION_VOLUME}, so it cannot overflow (§21.9 integer-only
     * math).
     */
    public long volumeUpperBound() {
        return (maxX() - minX() + 1) * (maxY() - minY() + 1) * (maxZ() - minZ() + 1);
    }

    /** Inclusive section-coordinate bounds (§21.1: floorDiv by 16). */
    public long sectionMinX() {
        return Math.floorDiv(minX(), 16);
    }

    public long sectionMinY() {
        return Math.floorDiv(minY(), 16);
    }

    public long sectionMinZ() {
        return Math.floorDiv(minZ(), 16);
    }

    public long sectionMaxX() {
        return Math.floorDiv(maxX(), 16);
    }

    public long sectionMaxY() {
        return Math.floorDiv(maxY(), 16);
    }

    public long sectionMaxZ() {
        return Math.floorDiv(maxZ(), 16);
    }

    // --- shared validation and iteration ---

    /** Rejects coordinates outside the int-representable world space. */
    static void validateCoordinate(long value, String what) {
        if (value < MIN_COORDINATE || value > MAX_COORDINATE) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    what + " outside world coordinate space: " + value);
        }
    }

    /**
     * Overflow-safe volume cap check (§20.12): each factor is positive, and
     * no intermediate product exceeds the cap before multiplying.
     */
    static void validateVolume(long spanX, long spanY, long spanZ) {
        if (spanX > MAX_SELECTION_VOLUME || spanY > MAX_SELECTION_VOLUME
                || spanZ > MAX_SELECTION_VOLUME) {
            throwSelectionVolumeExceeded();
        }
        if (spanX > MAX_SELECTION_VOLUME / spanY) {
            throwSelectionVolumeExceeded();
        }
        long xz = spanX * spanY;
        if (xz > MAX_SELECTION_VOLUME / spanZ) {
            throwSelectionVolumeExceeded();
        }
        if (xz * spanZ > MAX_SELECTION_VOLUME) {
            throwSelectionVolumeExceeded();
        }
    }

    private static void throwSelectionVolumeExceeded() {
        throw new DeltaException(ErrorCode.E_TOO_LARGE,
                "selection volume exceeds cap " + MAX_SELECTION_VOLUME);
    }

    /**
     * Iterates every section overlapping the selection's bounding box in the
     * stable order (increasing y, then z, then x — §21.1), classifying each.
     * Lazy: no section list is materialized; the touched-section count is
     * bounded by the volume cap.
     */
    public final void forEachSection(SectionVisitor visitor) {
        long minY = sectionMinY();
        long maxY = sectionMaxY();
        long minZ = sectionMinZ();
        long maxZ = sectionMaxZ();
        long minX = sectionMinX();
        long maxX = sectionMaxX();
        for (long sy = minY; sy <= maxY; sy++) {
            for (long sz = minZ; sz <= maxZ; sz++) {
                for (long sx = minX; sx <= maxX; sx++) {
                    visitor.visitSection(sx, sy, sz, classifySection(sx, sy, sz));
                }
            }
        }
    }

    /**
     * Walks the 4096 positions of one section in storage order (y-major,
     * x-minor — §21.1) and visits each block that the predicate accepts.
     * Callers skip classification OUTSIDE sections and may bulk-handle
     * INSIDE sections without this walk.
     */
    public final void forEachPositionInSection(long sectionX, long sectionY,
            long sectionZ, PositionVisitor visitor) {
        long baseX = sectionX << 4;
        long baseY = sectionY << 4;
        long baseZ = sectionZ << 4;
        for (int ly = 0; ly < 16; ly++) {
            long y = baseY + ly;
            for (int lz = 0; lz < 16; lz++) {
                long z = baseZ + lz;
                for (int lx = 0; lx < 16; lx++) {
                    long x = baseX + lx;
                    if (contains(x, y, z)) {
                        visitor.visitPosition(x, y, z);
                    }
                }
            }
        }
    }

    /** Writes the shape-specific body; the header and CRC are shared. */
    abstract void writeBody(ByteArrayOutputStream out);

    /** Serializes with magic, version and a CRC32 footer (§20.1). */
    public final byte[] serialize() {
        ByteArrayOutputStream body = new ByteArrayOutputStream(64);
        FormatIO.writeInt(body, MAGIC);
        FormatIO.writeInt(body, FORMAT_VERSION);
        writeBody(body);
        return FormatIO.withCrcFooter(body.toByteArray());
    }

    /**
     * Parses a serialized selection. Hostile input is rejected before
     * allocation (§20.1); geometry caps are re-validated on read so a stored
     * description can never smuggle an oversized region past the server.
     *
     * @throws DeltaException E_MALFORMED on structural problems, E_TOO_LARGE
     *     on declared geometry beyond caps
     */
    public static Selection parse(byte[] data) {
        FormatIO.Cursor c = new FormatIO.Cursor(data);
        if (c.readInt() != MAGIC) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "unknown magic");
        }
        int version = c.readInt();
        if (version != FORMAT_VERSION) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "unsupported format version " + version);
        }
        int type = c.readVarint();
        Selection selection;
        if (type == TYPE_BOX) {
            selection = BoxSelection.readBody(c);
        } else if (type == TYPE_SPHERE) {
            selection = SphereSelection.readBody(c);
        } else if (type == TYPE_CYLINDER) {
            selection = CylinderSelection.readBody(c);
        } else if (type == TYPE_ELLIPSOID) {
            selection = EllipsoidSelection.readBody(c);
        } else if (type == TYPE_POLYGON_PRISM) {
            selection = PolygonPrismSelection.readBody(c);
        } else {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "unknown selection type: " + type);
        }
        // The CRC footer is the last 4 bytes; the payload is everything
        // before it. Minimum artifact: magic + version + 1-byte type + CRC.
        if (data.length < 13) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "truncated input");
        }
        if (FormatIO.crcOver(data, 0, data.length - 4) != c.readInt()) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "checksum mismatch");
        }
        if (!c.atEnd()) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "trailing bytes");
        }
        return selection;
    }
}
