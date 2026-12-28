package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Selection unit tests (§3.3, §21.1): bounds/containment, exact section
 * classification, deterministic iteration order, caps and versioned
 * serialization round trips.
 */
class SelectionTest {

    private static void expectCode(ErrorCode code, Runnable r) {
        DeltaException e = assertThrows(DeltaException.class, r::run);
        assertEquals(code, e.code());
    }

    private static String trip(long sx, long sy, long sz,
            Selection.SectionClass c) {
        return sx + "," + sy + "," + sz + ":" + c;
    }

    @Test
    void boxContainmentAndBounds() {
        Selection box = Selection.box(-10, -5, -3, 10, 5, 3);
        assertEquals(-10, box.minX());
        assertEquals(10, box.maxX());
        assertTrue(box.contains(-10, -5, -3)); // corner
        assertTrue(box.contains(10, 5, 3)); // opposite corner
        assertTrue(box.contains(0, 0, 0)); // interior
        assertTrue(box.contains(-9, -4, -2));
        assertFalse(box.contains(-11, 0, 0));
        assertFalse(box.contains(0, 6, 0));
        assertFalse(box.contains(0, 0, 4));
        // Empty interior volume still counts: min == max is a single block.
        Selection point = Selection.box(7, 7, 7, 7, 7, 7);
        assertTrue(point.contains(7, 7, 7));
        assertFalse(point.contains(8, 7, 7));
    }

    @Test
    void sectionRangeUsesFloorDivForNegativeCoordinates() {
        // Block -1 lives in section -1 (floorDiv), offset 15.
        Selection box = Selection.box(-1, -1, -1, 0, 0, 0);
        assertEquals(-1, box.sectionMinX());
        assertEquals(0, box.sectionMaxX());
        assertEquals(-1, box.sectionMinY());
        assertEquals(-1, box.sectionMinZ());
        // Section -1 covers blocks -16..-1, so all four blocks are touched.
        List<String> seen = new ArrayList<>();
        box.forEachSection((sx, sy, sz, c) -> seen.add(trip(sx, sy, sz, c)));
        assertEquals(8, seen.size()); // 2x2x2 sections, all PARTIAL
        for (String s : seen) {
            assertTrue(s.endsWith(":PARTIAL"), s);
        }
    }

    @Test
    void sphereContainmentIsIntegerExact() {
        Selection sphere = Selection.sphere(0, 0, 0, 2);
        assertTrue(sphere.contains(2, 0, 0)); // on the boundary
        assertTrue(sphere.contains(0, 0, -2));
        assertTrue(sphere.contains(1, 1, 1)); // 3 <= 4
        assertFalse(sphere.contains(1, 1, 2)); // 6 > 4
        assertFalse(sphere.contains(0, 0, 3));
        // Diagonal at exactly the radius squared: 1+4+4 = 9 > 4 -> out.
        assertFalse(sphere.contains(1, 2, 2));
        Selection r0 = Selection.sphere(5, 5, 5, 0);
        assertTrue(r0.contains(5, 5, 5));
        assertFalse(r0.contains(5, 5, 6));
        // Negative center, asymmetric radii of containment.
        Selection neg = Selection.sphere(-100, -100, -100, 3);
        assertTrue(neg.contains(-103, -100, -100));
        assertTrue(neg.contains(-97, -100, -100));
        assertFalse(neg.contains(-96, -100, -100));
    }

    @Test
    void sphereClassificationIsExactFromCornerMath() {
        // r = 14 around (8,8,8): every corner of section (0,0,0) is within
        // sqrt(192) ~ 13.86 -> fully inside; the bulk path applies.
        Selection inside = Selection.sphere(8, 8, 8, 14);
        assertEquals(Selection.SectionClass.INSIDE, inside.classifySection(0, 0, 0));
        // Same sphere, adjacent section: farthest corner distance 23 > 14.
        assertEquals(Selection.SectionClass.PARTIAL, inside.classifySection(1, 0, 0));
        // Far away: closest distance 152 > 14.
        assertEquals(Selection.SectionClass.OUTSIDE, inside.classifySection(10, 0, 0));
        // Radius 1 at the origin straddles the section corner.
        Selection tiny = Selection.sphere(0, 0, 0, 1);
        assertEquals(Selection.SectionClass.PARTIAL, tiny.classifySection(0, 0, 0));
        assertEquals(Selection.SectionClass.OUTSIDE, tiny.classifySection(1, 0, 0));
        // Symmetry: negative center mirrors the positive case.
        Selection neg = Selection.sphere(-8, -8, -8, 14);
        assertEquals(Selection.SectionClass.INSIDE, neg.classifySection(-1, -1, -1));
        // Section entirely outside the coordinate space.
        assertEquals(Selection.SectionClass.OUTSIDE,
                tiny.classifySection(Selection.MAX_SECTION + 1, 0, 0));
    }

    @Test
    void sectionIterationOrderIsYThenZThenX() {
        // 2x2x2 section block: expect y outermost, z middle, x innermost.
        Selection box = Selection.box(0, 0, 0, 31, 31, 31);
        List<String> seen = new ArrayList<>();
        box.forEachSection((sx, sy, sz, c) -> seen.add(trip(sx, sy, sz, c)));
        // The bbox covers every section exactly, so all classify INSIDE;
        // order is what matters here.
        List<String> expected = List.of(
                "0,0,0:INSIDE", "1,0,0:INSIDE",
                "0,0,1:INSIDE", "1,0,1:INSIDE",
                "0,1,0:INSIDE", "1,1,0:INSIDE",
                "0,1,1:INSIDE", "1,1,1:INSIDE");
        assertEquals(expected, seen);
    }

    @Test
    void positionWalkFollowsStorageOrder() {
        // One full section: every position visited exactly once, in
        // (y << 8) | (z << 4) | x linear order (§21.1).
        Selection box = Selection.box(0, 0, 0, 15, 15, 15);
        List<Integer> indices = new ArrayList<>();
        box.forEachPositionInSection(0, 0, 0, (x, y, z) ->
                indices.add((int) ((y << 8) | (z << 4) | x)));
        assertEquals(4096, indices.size());
        for (int i = 1; i < indices.size(); i++) {
            assertTrue(indices.get(i) > indices.get(i - 1), "not increasing at " + i);
        }
        assertEquals(0, (int) indices.get(0));
        assertEquals(4095, (int) indices.get(4095));
        // A predicate-restricted box visits only members, still in order.
        List<Integer> corners = new ArrayList<>();
        Selection sphere = Selection.sphere(0, 0, 0, 15);
        box.forEachPositionInSection(0, 0, 0, (x, y, z) -> {
            if (sphere.contains(x, y, z)) {
                corners.add((int) ((y << 8) | (z << 4) | x));
            }
        });
        assertTrue(corners.size() < 4096); // a ball is not the whole cube
        for (int i = 1; i < corners.size(); i++) {
            assertTrue(corners.get(i) > corners.get(i - 1));
        }
    }

    @Test
    void capsRejectOversizedGeometry() {
        // Per-axis span beyond the cap.
        expectCode(ErrorCode.E_TOO_LARGE,
                () -> Selection.box(0, 0, 0, Selection.MAX_AXIS_SPAN + 1, 0, 0));
        // Volume beyond the cap: 65536 x 65536 x 64 ~ 2.7e11 > 2^28.
        expectCode(ErrorCode.E_TOO_LARGE,
                () -> Selection.box(0, 0, 0, 65535, 65535, 63));
        // Coordinates outside the int-representable world space.
        expectCode(ErrorCode.E_TOO_LARGE,
                () -> Selection.box(Selection.MIN_COORDINATE - 1, 0, 0, 0, 0, 0));
        expectCode(ErrorCode.E_TOO_LARGE,
                () -> Selection.box(0, 0, 0, Selection.MAX_COORDINATE + 1, 0, 0));
        // Sphere: negative radius, radius beyond cap, volume beyond cap.
        expectCode(ErrorCode.E_MALFORMED, () -> Selection.sphere(0, 0, 0, -1));
        expectCode(ErrorCode.E_TOO_LARGE,
                () -> Selection.sphere(0, 0, 0, Selection.MAX_AXIS_SPAN + 1));
        expectCode(ErrorCode.E_TOO_LARGE, () -> Selection.sphere(0, 0, 0, 1000));
        // min > max is malformed.
        expectCode(ErrorCode.E_MALFORMED, () -> Selection.box(1, 0, 0, 0, 0, 0));
        // The cap boundary itself is valid.
        Selection edge = Selection.box(0, 0, 0, 159, 249, 9); // 160*250*10 = 400k
        assertTrue(edge.contains(0, 0, 0));
        // A small sphere stays valid (r = 60 -> 121^3 ~ 1.8M, far below cap).
        assertTrue(Selection.sphere(0, 0, 0, 60).contains(0, 0, 0));
    }

    @Test
    void serializationRoundTripsBothTypes() {
        Selection box = Selection.box(-100, -50, -25, 50, 10, 30);
        byte[] boxBytes = box.serialize();
        Selection box2 = Selection.parse(boxBytes);
        assertEquals(box.minX(), box2.minX());
        assertEquals(box.maxY(), box2.maxY());
        assertTrue(box2.contains(-99, -49, -24));
        assertFalse(box2.contains(51, 10, 30));
        assertArrayEqualsBytes(boxBytes, box2.serialize());

        Selection sphere = Selection.sphere(-3, 7, -9, 5);
        byte[] sphereBytes = sphere.serialize();
        Selection sphere2 = Selection.parse(sphereBytes);
        assertTrue(sphere2.contains(-3, 7, -4)); // boundary along z
        assertFalse(sphere2.contains(-3, 7, -3));
        assertArrayEqualsBytes(sphereBytes, sphere2.serialize());
        // Distinct shapes keep their wire type byte.
        assertTrue(box2 instanceof BoxSelection);
        assertTrue(sphere2 instanceof SphereSelection);
    }

    @Test
    void cylinderContainmentIsIntegerExact() {
        Selection cyl = Selection.cylinder(0, 0, 0, 2, 5, SelectionAxis.Y, false);
        assertEquals(-2, cyl.minY()); // height span -2..2
        assertEquals(2, cyl.maxY());
        assertEquals(-2, cyl.minX());
        assertEquals(2, cyl.maxX());
        assertTrue(cyl.contains(2, 0, 0)); // radial boundary
        assertTrue(cyl.contains(1, 2, 1)); // top rim
        assertTrue(cyl.contains(0, -2, 0)); // bottom center
        assertFalse(cyl.contains(3, 0, 0)); // radial outside
        assertFalse(cyl.contains(0, 3, 0)); // above the height span
        assertFalse(cyl.contains(0, -3, 0));
        // Hollow: the shell only, one block thick.
        Selection shell = Selection.cylinder(0, 0, 0, 3, 3, SelectionAxis.Y, true);
        assertTrue(shell.contains(3, 0, 0)); // on the shell
        assertTrue(shell.contains(2, 1, 1)); // 4+1 = 5 > 4, <= 9
        assertFalse(shell.contains(0, 0, 0)); // inside the inner radius
        assertFalse(shell.contains(2, 0, 0)); // inner radius boundary: not hollow
        assertFalse(shell.contains(4, 0, 0)); // outside the outer radius
    }

    @Test
    void cylinderClassification() {
        // Radius 14, height 17 around (8, 8, 8) on Y: section (0,0,0) is
        // fully inside (farthest radial corner sqrt(128) ~ 11.3 < 14).
        Selection cyl = Selection.cylinder(8, 8, 8, 14, 17, SelectionAxis.Y, false);
        assertEquals(Selection.SectionClass.INSIDE, cyl.classifySection(0, 0, 0));
        assertEquals(Selection.SectionClass.OUTSIDE, cyl.classifySection(10, 0, 0));
        assertEquals(Selection.SectionClass.PARTIAL, cyl.classifySection(1, 0, 0));
        // Hollow never bulk-handles, even for a fully-enclosing section.
        Selection shell = Selection.cylinder(8, 8, 8, 14, 17, SelectionAxis.Y, true);
        assertEquals(Selection.SectionClass.PARTIAL, shell.classifySection(0, 0, 0));
    }

    @Test
    void ellipsoidContainmentIsIntegerExact() {
        Selection ell = Selection.ellipsoid(0, 0, 0, 3, 1, 2, false);
        assertTrue(ell.contains(3, 0, 0)); // boundary along x
        assertTrue(ell.contains(0, 1, 0)); // boundary along y
        assertTrue(ell.contains(0, 0, 2)); // boundary along z
        assertTrue(ell.contains(1, 0, 1)); // 1/9 + 1/4 < 1
        assertFalse(ell.contains(1, 1, 1)); // 1/9 + 1 + 1/4 > 1
        assertFalse(ell.contains(4, 0, 0));
        // Hollow: outer boundary only.
        Selection shell = Selection.ellipsoid(0, 0, 0, 2, 2, 2, true);
        assertTrue(shell.contains(2, 0, 0));
        assertFalse(shell.contains(0, 0, 0));
        assertFalse(shell.contains(1, 0, 0)); // inner radius 1 boundary
    }

    @Test
    void polygonPrismContainment() {
        // Square in (X, Z), extruded along Y: y in [9, 11].
        long[][] square = {{0, 0}, {4, 0}, {4, 4}, {0, 4}};
        Selection prism = Selection.polygonPrism(square, SelectionAxis.Y, 10, 3, false);
        assertEquals(9, prism.minY());
        assertEquals(11, prism.maxY());
        assertTrue(prism.contains(2, 10, 2));
        assertTrue(prism.contains(0, 9, 0)); // corner
        assertFalse(prism.contains(5, 10, 2)); // outside the square
        assertFalse(prism.contains(2, 12, 2)); // above the extrusion
        // Hollow: only points more than one block from every edge.
        Selection hollow = Selection.polygonPrism(square, SelectionAxis.Y, 10, 3, true);
        assertTrue(hollow.contains(2, 10, 2));
        assertFalse(hollow.contains(1, 10, 1)); // one block from the corner edges
        assertFalse(hollow.contains(0, 10, 0)); // on the boundary
    }

    @Test
    void newShapeCapsRejectOversizedGeometry() {
        expectCode(ErrorCode.E_MALFORMED,
                () -> Selection.cylinder(0, 0, 0, 2, 0, SelectionAxis.Y, false));
        expectCode(ErrorCode.E_TOO_LARGE,
                () -> Selection.cylinder(0, 0, 0, Selection.MAX_AXIS_SPAN + 1, 1,
                        SelectionAxis.Y, false));
        expectCode(ErrorCode.E_TOO_LARGE,
                () -> Selection.ellipsoid(0, 0, 0, Selection.MAX_AXIS_SPAN + 1, 1, 1, false));
        expectCode(ErrorCode.E_MALFORMED, () -> Selection.polygonPrism(
                new long[][] {{0, 0}, {1, 1}}, SelectionAxis.Y, 0, 1, false));
        expectCode(ErrorCode.E_MALFORMED, () -> Selection.polygonPrism(
                new long[][] {{0, 0}, {4, 0}, {4, 0}, {0, 4}}, SelectionAxis.Y, 0, 1, false));
    }

    @Test
    void serializationRoundTripsNewShapeTypes() {
        Selection cyl = Selection.cylinder(-3, 7, -9, 5, 7, SelectionAxis.Z, true);
        byte[] cylBytes = cyl.serialize();
        Selection cyl2 = Selection.parse(cylBytes);
        assertTrue(cyl2 instanceof CylinderSelection);
        assertTrue(cyl2.contains(2, 7, -9)); // radial rim (dx = 5) along x
        assertFalse(cyl2.contains(-3, 7, -9)); // center: hollow excludes
        assertFalse(cyl2.contains(-3, 7, -5)); // above the height span (-12..-6)
        assertArrayEqualsBytes(cylBytes, cyl2.serialize());

        Selection ell = Selection.ellipsoid(2, -4, 6, 3, 2, 5, false);
        Selection ell2 = Selection.parse(ell.serialize());
        assertTrue(ell2 instanceof EllipsoidSelection);
        assertTrue(ell2.contains(5, -4, 6));
        assertFalse(ell2.contains(6, -4, 6));

        long[][] square = {{0, 0}, {4, 0}, {4, 4}, {0, 4}};
        Selection prism = Selection.polygonPrism(square, SelectionAxis.Y, 10, 3, true);
        Selection prism2 = Selection.parse(prism.serialize());
        assertTrue(prism2 instanceof PolygonPrismSelection);
        assertTrue(prism2.contains(2, 10, 2));
        assertFalse(prism2.contains(1, 10, 1));
        assertArrayEqualsBytes(prism.serialize(), prism2.serialize());
    }

    private static void assertArrayEqualsBytes(byte[] a, byte[] b) {
        org.junit.jupiter.api.Assertions.assertArrayEquals(a, b);
    }

    /** Hand-builds a selection artifact with hostile declared fields. */
    private static byte[] hostileArtifact(int type, long... coords) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FormatIO.writeInt(out, Selection.MAGIC);
        FormatIO.writeInt(out, Selection.FORMAT_VERSION);
        FormatIO.writeVarint(out, type);
        for (long v : coords) {
            FormatIO.writeSignedLongVarint(out, v);
        }
        byte[] payload = out.toByteArray();
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(payload);
        int checksum = (int) crc.getValue();
        FormatIO.writeInt(out, checksum);
        return out.toByteArray();
    }

    @Test
    void hostileBytesAreRejected() {
        byte[] good = Selection.sphere(1, 2, 3, 4).serialize();
        // Bad magic.
        byte[] badMagic = good.clone();
        badMagic[0] ^= (byte) 0xFF;
        expectCode(ErrorCode.E_MALFORMED, () -> Selection.parse(badMagic));
        // Unsupported version.
        byte[] badVersion = good.clone();
        badVersion[4] = (byte) (Selection.FORMAT_VERSION + 1);
        expectCode(ErrorCode.E_MALFORMED, () -> Selection.parse(badVersion));
        // Unknown type ordinal.
        byte[] unknownType = hostileArtifact(Selection.TYPE_BOX + 1, 0, 0, 0, 0, 0, 0);
        expectCode(ErrorCode.E_MALFORMED, () -> Selection.parse(unknownType));
        // Corrupted checksum.
        byte[] badCrc = good.clone();
        badCrc[badCrc.length - 1] ^= (byte) 0xFF;
        expectCode(ErrorCode.E_MALFORMED, () -> Selection.parse(badCrc));
        // Trailing bytes.
        byte[] withTrailer = java.util.Arrays.copyOf(good, good.length + 1);
        expectCode(ErrorCode.E_MALFORMED, () -> Selection.parse(withTrailer));
        // Truncated input.
        byte[] truncated = java.util.Arrays.copyOf(good, good.length / 2);
        expectCode(ErrorCode.E_MALFORMED, () -> Selection.parse(truncated));
        // Declared geometry beyond caps is rejected on read, not just at
        // construction: span past MAX_AXIS_SPAN.
        byte[] hugeSpan = hostileArtifact(Selection.TYPE_BOX,
                0, 0, 0, Selection.MAX_AXIS_SPAN + 1, 0, 0);
        expectCode(ErrorCode.E_TOO_LARGE, () -> Selection.parse(hugeSpan));
        // Coordinates outside the world space.
        byte[] hugeCoord = hostileArtifact(Selection.TYPE_BOX,
                Selection.MIN_COORDINATE - 1, 0, 0, 0, 0, 0);
        expectCode(ErrorCode.E_TOO_LARGE, () -> Selection.parse(hugeCoord));
        // Sphere radius beyond cap.
        byte[] hugeRadius = hostileArtifact(Selection.TYPE_SPHERE, 0, 0, 0,
                Selection.MAX_AXIS_SPAN + 1);
        expectCode(ErrorCode.E_TOO_LARGE, () -> Selection.parse(hugeRadius));
    }

    @Test
    void volumeUpperBoundCoversMembers() {
        // Box: exact product of axis spans (§20.12 pre-allocation cap).
        assertEquals(1L, Selection.box(5, 5, 5, 5, 5, 5).volumeUpperBound());
        assertEquals(8L * 71L * 8L, Selection.box(0, 64, 0, 7, 134, 7).volumeUpperBound());
        // Negative coordinates: spans behave identically.
        assertEquals(2L * 3L * 4L, Selection.box(-1, -2, -3, 0, 0, 0).volumeUpperBound());
        // Sphere: the bounding-box product is a conservative bound — the
        // ball is inside its bbox, so the exact member count never exceeds
        // it (§21.9 integer math).
        Selection sphere = Selection.sphere(0, 64, 0, 10);
        assertEquals(21L * 21L * 21L, sphere.volumeUpperBound());
        long trueCount = 0;
        for (long x = -10; x <= 10; x++) {
            for (long y = 54; y <= 74; y++) {
                for (long z = -10; z <= 10; z++) {
                    if (sphere.contains(x, y, z)) {
                        trueCount++;
                    }
                }
            }
        }
        assertTrue(trueCount > 0 && sphere.volumeUpperBound() >= trueCount);
    }
}
