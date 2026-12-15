package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Transform unit tests (§21.6, issue #134): exact position arithmetic for
 * translate/rotate/mirror, section-boundary regrouping, descriptor-table
 * passthrough, invertibility pins, and typed rejection when transformed
 * coordinates leave the int section space. The property laws (§11, §17.4)
 * live in {@link CorePropertyTest}.
 */
class PatchTransformTest {

    private static final BlockDescriptor STONE = BlockDescriptor.of("minecraft:stone");
    private static final BlockDescriptor AIR = BlockDescriptor.of("minecraft:air");

    private static final BlockDescriptor[] TABLE = {STONE, AIR};

    /** Patch with exactly one non-KEEP position at the global coords. */
    private static Patch singleBlock(long x, long y, long z, int ref) {
        long sx = Math.floorDiv(x, 16);
        long sy = Math.floorDiv(y, 16);
        long sz = Math.floorDiv(z, 16);
        int[] r = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(r, -1);
        int local = (int) (((y - sy * 16) << 8) | ((z - sz * 16) << 4) | (x - sx * 16));
        r[local] = ref;
        return Patch.of(TABLE,
                List.of(SectionDelta.fromDescriptorRefs((int) sx, (int) sy, (int) sz, r)));
    }

    /** Two blocks in two sections: STONE at (0,0,0), AIR at (-7,0,2). */
    private static Patch twoBlocks() {
        int[] r1 = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(r1, -1);
        r1[0] = 0; // STONE at (0,0,0), section (0,0,0)
        int[] r2 = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(r2, -1);
        r2[41] = 1; // local 41 = lx 9, lz 2 → AIR at (-16+9, 0, 0+2), section (-1,0,0)
        return Patch.of(TABLE, List.of(
                SectionDelta.fromDescriptorRefs(-1, 0, 0, r2),
                SectionDelta.fromDescriptorRefs(0, 0, 0, r1)));
    }

    /** Descriptor-table index at the global position, -1 when KEEP or absent. */
    private static int refAtGlobal(Patch p, long x, long y, long z) {
        int sx = (int) Math.floorDiv(x, 16);
        int sy = (int) Math.floorDiv(y, 16);
        int sz = (int) Math.floorDiv(z, 16);
        for (SectionDelta s : p.sections()) {
            if (s.sectionX() == sx && s.sectionY() == sy && s.sectionZ() == sz) {
                int local = (int) (((y - sy * 16L) << 8) | ((z - sz * 16L) << 4)
                        | (x - sx * 16L));
                int st = s.states()[local];
                return st == SectionDelta.KEEP ? -1 : s.localToDescriptor()[st];
            }
        }
        return -1;
    }

    @Test
    void translateRegroupsPositionsAcrossSectionBoundaries() {
        Patch p = singleBlock(15, 0, 0, 0); // section (0,0,0), lx 15
        Patch t = p.translated(1, 0, 0); // → global (16,0,0): section (1,0,0), lx 0
        assertEquals(0, refAtGlobal(t, 16, 0, 0), "block lands at (16,0,0)");
        assertEquals(-1, refAtGlobal(t, 15, 0, 0), "source vacated");
        assertEquals(1, t.sections().size());
        assertEquals(1, t.sections().get(0).sectionX());
    }

    @Test
    void translateHandlesNegativeAndMultiSectionOffsets() {
        Patch p = singleBlock(0, 0, 0, 1);
        Patch neg = p.translated(-1, 0, 0); // global (-1,0,0): section (-1,0,0), lx 15
        assertEquals(1, refAtGlobal(neg, -1, 0, 0));
        Patch far = p.translated(17, 33, -17); // global (17,33,-17): section (1,2,-2)
        assertEquals(1, refAtGlobal(far, 17, 33, -17));
        assertEquals(-1, refAtGlobal(far, 0, 0, 0), "source vacated");
    }

    @Test
    void rotateQuarterTurnsMapExactPositions() {
        Patch p = singleBlock(3, 0, 5, 0);
        // Right-handed about +Y: one quarter turn maps (x,z) → (z,−x).
        assertEquals(0, refAtGlobal(p.rotatedVertical(1), 5, 0, -3));
        assertEquals(-1, refAtGlobal(p.rotatedVertical(1), 3, 0, 5), "source vacated");
        assertEquals(0, refAtGlobal(p.rotatedVertical(2), -3, 0, -5));
        assertEquals(0, refAtGlobal(p.rotatedVertical(3), -5, 0, 3));
        // Y is untouched by vertical-axis rotation.
        Patch tall = singleBlock(3, 40, 5, 0);
        assertEquals(0, refAtGlobal(tall.rotatedVertical(1), 5, 40, -3));
    }

    @Test
    void rotateNormalizesModFourAndInverts() {
        Patch p = twoBlocks();
        byte[] bytes = p.serialize();
        assertArrayEquals(bytes, p.rotatedVertical(0).serialize(), "zero turns is identity");
        assertArrayEquals(bytes, p.rotatedVertical(4).serialize(), "four turns is identity");
        assertArrayEquals(bytes, p.rotatedVertical(-4).serialize(), "negative four turns");
        assertArrayEquals(p.rotatedVertical(3).serialize(), p.rotatedVertical(-1).serialize(),
                "-1 normalizes to 3");
        assertArrayEquals(bytes, p.rotatedVertical(1).rotatedVertical(3).serialize(),
                "one then three quarter turns is identity");
        // Both images land in section (0,0,0): (0,0,0) is the rotation's
        // fixed point; (−7,0,2) → (2,0,7).
        Patch r = p.rotatedVertical(1);
        assertEquals(1, r.sections().size(), "images regrouped into one section");
        assertEquals(0, refAtGlobal(r, 0, 0, 0));
        assertEquals(1, refAtGlobal(r, 2, 0, 7));
        assertEquals(-1, refAtGlobal(r, -7, 0, 2), "source vacated");
    }

    @Test
    void mirrorAxesNegateExactCoordinates() {
        Patch p = singleBlock(3, 2, 5, 0);
        assertEquals(0, refAtGlobal(p.mirrored(Patch.MirrorAxis.X), -3, 2, 5));
        assertEquals(0, refAtGlobal(p.mirrored(Patch.MirrorAxis.Y), 3, -2, 5));
        assertEquals(0, refAtGlobal(p.mirrored(Patch.MirrorAxis.Z), 3, 2, -5));
        byte[] bytes = p.serialize();
        assertArrayEquals(bytes,
                p.mirrored(Patch.MirrorAxis.X).mirrored(Patch.MirrorAxis.X).serialize(),
                "double mirror X is identity");
        assertArrayEquals(bytes,
                p.mirrored(Patch.MirrorAxis.Y).mirrored(Patch.MirrorAxis.Y).serialize(),
                "double mirror Y is identity");
        assertArrayEquals(bytes,
                p.mirrored(Patch.MirrorAxis.Z).mirrored(Patch.MirrorAxis.Z).serialize(),
                "double mirror Z is identity");
        // Section-boundary pins: 16 → −16 (section (−1,0,0), lx 0) and
        // −1 → 1 (section (0,0,0), lx 1).
        Patch edge = singleBlock(16, 0, 0, 1);
        assertEquals(1, refAtGlobal(edge.mirrored(Patch.MirrorAxis.X), -16, 0, 0));
        Patch edge2 = singleBlock(-1, 0, 0, 1);
        assertEquals(1, refAtGlobal(edge2.mirrored(Patch.MirrorAxis.X), 1, 0, 0));
    }

    @Test
    void transformsLeaveDescriptorTableUnchanged() {
        Patch p = twoBlocks();
        assertArrayEquals(TABLE, p.translated(5, 5, 5).descriptorTable());
        assertArrayEquals(TABLE, p.rotatedVertical(2).descriptorTable());
        assertArrayEquals(TABLE, p.mirrored(Patch.MirrorAxis.Z).descriptorTable());
        // States are not rewritten in core (§21.6 block-states column is an
        // apply-time concern): the same descriptor rides to the image
        // position. AIR at (−7,0,2) → (7,0,2) under mirror X.
        Patch m = p.mirrored(Patch.MirrorAxis.X);
        assertEquals(refAtGlobal(p, -7, 0, 2), refAtGlobal(m, 7, 0, 2));
    }

    @Test
    void transformsOfEmptyStayEmpty() {
        Patch empty = Patch.empty();
        assertTrue(empty.translated(5, -5, 0).isEmpty());
        assertTrue(empty.rotatedVertical(3).isEmpty());
        assertTrue(empty.mirrored(Patch.MirrorAxis.Y).isEmpty());
        assertArrayEquals(empty.serialize(), empty.translated(1, 2, 3).serialize());
    }

    @Test
    void overflowPastIntSectionSpaceIsTyped() {
        int[] rHi = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(rHi, -1);
        rHi[15] = 0; // lx 15 — one block from the section's far edge
        Patch atMax = Patch.of(TABLE,
                List.of(SectionDelta.fromDescriptorRefs(Integer.MAX_VALUE, 0, 0, rHi)));
        // Global x = (2^31−1)·16 + 15; +1 crosses into section 2^31 — past int.
        DeltaException e = assertThrows(DeltaException.class, () -> atMax.translated(1, 0, 0));
        assertEquals(ErrorCode.E_TOO_LARGE, e.code());

        int[] rLo = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(rLo, -1);
        rLo[0] = 0; // lx 0 — one block from the section's near edge
        Patch atMin = Patch.of(TABLE,
                List.of(SectionDelta.fromDescriptorRefs(Integer.MIN_VALUE, 0, 0, rLo)));
        assertEquals(ErrorCode.E_TOO_LARGE,
                assertThrows(DeltaException.class, () -> atMin.translated(-1, 0, 0)).code());
        // Mirror negates past the opposite extreme: −(2^31·16) → section 2^31.
        assertEquals(ErrorCode.E_TOO_LARGE,
                assertThrows(DeltaException.class,
                        () -> atMin.mirrored(Patch.MirrorAxis.X)).code());
    }

    @Test
    void sparseFarApartSectionsTransformWithoutBlowup() {
        int[] r = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(r, -1);
        r[0] = 0;
        Patch p = Patch.of(TABLE, List.of(
                SectionDelta.fromDescriptorRefs(0, 0, 0, r),
                SectionDelta.fromDescriptorRefs(1_000_000, 0, 0, r)));
        // Forward iteration over non-KEEP positions only — no bounding-box
        // scan between the far-apart sections.
        Patch t = p.translated(1, 0, 0);
        assertEquals(2, t.sections().size());
        assertEquals(0, refAtGlobal(t, 1, 0, 0));
        assertEquals(0, refAtGlobal(t, 16_000_001, 0, 0));
    }

    @Test
    void transformsDistributeOverComposition() {
        Patch a = singleBlock(3, 0, 5, 0); // STONE
        Patch b = singleBlock(3, 0, 5, 1); // AIR overlaying the same position
        Patch composed = Patch.compose(a, b);
        int dx = 2;
        int dy = 1;
        int dz = -3;
        assertArrayEquals(composed.translated(dx, dy, dz).serialize(),
                Patch.compose(a.translated(dx, dy, dz), b.translated(dx, dy, dz)).serialize(),
                "translate distributes over compose");
        assertArrayEquals(composed.rotatedVertical(1).serialize(),
                Patch.compose(a.rotatedVertical(1), b.rotatedVertical(1)).serialize(),
                "rotate distributes over compose");
        assertArrayEquals(composed.mirrored(Patch.MirrorAxis.X).serialize(),
                Patch.compose(a.mirrored(Patch.MirrorAxis.X),
                        b.mirrored(Patch.MirrorAxis.X)).serialize(),
                "mirror distributes over compose");
    }

    @Test
    void transformsAreDeterministicAcrossRuns() {
        Patch p = twoBlocks();
        assertArrayEquals(p.rotatedVertical(1).serialize(), p.rotatedVertical(1).serialize(),
                "rotate rebuild is deterministic");
        assertArrayEquals(p.translated(3, -4, 5).serialize(), p.translated(3, -4, 5).serialize(),
                "translate rebuild is deterministic");
    }
}
