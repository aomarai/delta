package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.jspecify.annotations.Nullable;

/**
 * Fill op tests (§21.3, §21.9): bulk path for inside sections, canonical
 * section order, membership fidelity, empty read set (no world dependency),
 * registration and byte-level determinism (golden hash).
 */
class FillOperationTest {

    private static BlockDescriptor stone() {
        return BlockDescriptor.of("minecraft:stone");
    }

    private static String sha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(data);
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    @Test
    void registrationUsesTypeIdSchemaVersionAndDeterminism() {
        List<Object[]> registered = new ArrayList<>();
        OperationRegistry registry = new OperationRegistry() {
            @Override
            public void register(int typeId, int schemaVersion, Determinism determinism) {
                registered.add(new Object[] {typeId, schemaVersion, determinism});
            }

            @Override
            public boolean isRegistered(int typeId) {
                return true;
            }

            @Override
            public @Nullable Determinism determinismOf(int typeId) {
                return registered.isEmpty() ? null : (Determinism) registered.get(0)[2];
            }
        };
        FillOperation.register(registry);
        assertEquals(1, registered.size());
        assertEquals(FillOperation.TYPE_ID, registered.get(0)[0]);
        assertEquals(FillOperation.SCHEMA_VERSION, registered.get(0)[1]);
        // The registry flag the §6.1 agreement check consumes (#109):
        // fill is deterministic (§21.9 — golden-hash stable).
        assertEquals(Determinism.DETERMINISTIC, registry.determinismOf(FillOperation.TYPE_ID));
    }

    @Test
    void singleSectionFillUsesBulkUniformPath() {
        // Section (0,0,0) fully inside: one UNIFORM delta, no per-block work.
        FillOperation op = new FillOperation(stone(),
                Selection.box(0, 0, 0, 15, 15, 15), 12345L);
        Patch patch = op.toPatch();
        assertEquals(1, patch.sections().size());
        SectionDelta delta = patch.sections().get(0);
        assertEquals(SectionDelta.Encoding.UNIFORM, delta.encoding());
        int[] states = delta.states();
        for (int s : states) {
            assertEquals(1, s); // local index 1 = target; 0 = KEEP
        }
        assertEquals(1, patch.descriptorTable().length);
        assertEquals("minecraft:stone",
                patch.descriptorTable()[0].name());
    }

    @Test
    void sectionsFollowCanonicalOrder() {
        FillOperation op = new FillOperation(stone(),
                Selection.box(0, 0, 0, 31, 31, 31), 7L);
        List<SectionDelta> sections = op.toPatch().sections();
        assertEquals(8, sections.size());
        // y outer, then z, then x (§21.1) — strictly increasing (y, z, x).
        String[] expected = {
                "0,0,0", "0,0,1", "0,1,0", "0,1,1",
                "1,0,0", "1,0,1", "1,1,0", "1,1,1"};
        for (int i = 0; i < expected.length; i++) {
            SectionDelta d = sections.get(i);
            assertEquals(expected[i],
                    d.sectionY() + "," + d.sectionZ() + "," + d.sectionX());
        }
    }

    @Test
    void partialSectionMembershipMatchesSelection() {
        // Box straddling section boundaries: every non-KEEP local state must
        // be exactly the selection's member positions, in storage order.
        Selection box = Selection.box(-3, 5, -3, 20, 9, 3);
        FillOperation op = new FillOperation(stone(), box, 99L);
        List<SectionDelta> sections = op.toPatch().sections();
        assertTrue(sections.size() >= 4);
        for (SectionDelta delta : sections) {
            long sx = delta.sectionX();
            long sy = delta.sectionY();
            long sz = delta.sectionZ();
            assertEquals(box.classifySection(sx, sy, sz),
                    delta.isAllKeep() ? Selection.SectionClass.OUTSIDE
                            : delta.encoding() == SectionDelta.Encoding.UNIFORM
                                    ? Selection.SectionClass.INSIDE
                                    : Selection.SectionClass.PARTIAL,
                    "classification for section " + sx + "," + sy + "," + sz);
            int[] states = delta.states();
            List<Integer> expected = new ArrayList<>();
            box.forEachPositionInSection(sx, sy, sz,
                    (x, y, z) -> expected.add((int) (((y - (sy << 4)) << 8)
                            | ((z - (sz << 4)) << 4) | (x - (sx << 4)))));
            List<Integer> actual = new ArrayList<>();
            for (int i = 0; i < states.length; i++) {
                if (states[i] != SectionDelta.KEEP) {
                    actual.add(i);
                }
            }
            assertEquals(expected, actual);
        }
    }

    @Test
    void fillIsByteDeterministicAndSeedIndependent() {
        Selection box = Selection.box(-17, 40, -8, 5, 77, 3);
        byte[] a = new FillOperation(stone(), box, 1L).toPatch().serialize();
        byte[] b = new FillOperation(stone(), box, 2L).toPatch().serialize();
        assertEquals(a.length, b.length);
        for (int i = 0; i < a.length; i++) {
            assertEquals(a[i], b[i], "byte " + i + " differs (v1 fill ignores seed)");
        }
        // Golden hash pin: identical (target, selection) -> identical bytes
        // on any platform/JVM (§21.9).
        // SHA-256 of serialize() for (stone, box(-17,40,-8)-(5,77,3), seed 1).
        assertEquals("dee1a63b8a7d22436ae0a825db7b178d58a566c71378bd6256fbe97f25b04f26",
                pinGolden(), "golden hash mismatch");
        // Different selection changes the artifact.
        byte[] c = new FillOperation(stone(), Selection.box(0, 0, 0, 15, 15, 15), 1L)
                .toPatch().serialize();
        assertTrue(!java.util.Arrays.equals(a, c));
    }

    /** The pinned artifact's digest, recomputed from the live op. */
    private String pinGolden() {
        return sha256(new FillOperation(stone(),
                Selection.box(-17, 40, -8, 5, 77, 3), 1L).toPatch().serialize());
    }

    @Test
    void patchSurvivesSerializationRoundTrip() {
        FillOperation op = new FillOperation(stone(),
                Selection.sphere(8, 8, 8, 20), 5L);
        Patch patch = op.toPatch();
        byte[] bytes = patch.serialize();
        Patch parsed = Patch.parse(bytes);
        assertEquals(patch.sections().size(), parsed.sections().size());
        assertEquals(patch.descriptorTable()[0].name(),
                parsed.descriptorTable()[0].name());
        for (int i = 0; i < patch.sections().size(); i++) {
            SectionDelta x = patch.sections().get(i);
            SectionDelta y = parsed.sections().get(i);
            assertEquals(x.sectionX(), y.sectionX());
            assertEquals(x.encoding(), y.encoding());
            assertTrue(java.util.Arrays.equals(x.body(), y.body()));
        }
    }

    @Test
    void largeSelectionStaysWithinCaps() {
        // 64x64x64 = 262144 blocks, far under the 2^28 cap; bulk + partial paths together.
        FillOperation op = new FillOperation(stone(),
                Selection.box(0, 0, 0, 63, 63, 63), 3L);
        Patch patch = op.toPatch();
        assertTrue(patch.sections().size() >= 16);
        // Over-cap selections are rejected at construction, before any op:
        // 65536 x 65536 x 64 ~ 2.7e11 > 2^28.
        assertThrows(DeltaException.class,
                () -> Selection.box(0, 0, 0, 65535, 65535, 63));
    }

    @Test
    void targetDescriptorIsCarriedIntoTable() {
        BlockDescriptor dirt = BlockDescriptor.of("minecraft:dirt",
                "snowy", "false");
        FillOperation op = new FillOperation(dirt, Selection.box(0, 0, 0, 3, 3, 3), 0L);
        Patch patch = op.toPatch();
        assertEquals(1, patch.descriptorTable().length);
        assertEquals("minecraft:dirt", patch.descriptorTable()[0].name());
        org.junit.jupiter.api.Assertions.assertArrayEquals(
                new String[] {"snowy"}, patch.descriptorTable()[0].propertyKeys());
    }
}
