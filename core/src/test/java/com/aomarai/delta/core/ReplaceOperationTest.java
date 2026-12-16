package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.jspecify.annotations.Nullable;

/**
 * {@link ReplaceOperation} unit laws (#150, §21.3): mask semantics against
 * deterministic fake old worlds (§6.5 — the fake world IS the fixture),
 * canonical section order, membership fidelity across section classes, and
 * byte-level determinism. Mirrors {@code FillOperationTest}'s discipline;
 * golden-hash coverage lives in {@code GoldenHashTest}'s replace entries.
 */
class ReplaceOperationTest {

    private static final BlockDescriptor STONE = BlockDescriptor.of("minecraft:stone");
    private static final BlockDescriptor DIRT = BlockDescriptor.of("minecraft:dirt");
    private static final BlockDescriptor GOLD = BlockDescriptor.of("minecraft:gold_block");

    /**
     * Deterministic fake old world (§6.5): parity stone/dirt on absolute
     * coordinates — (x+y+z) even is stone. Records its call count and the
     * window buffers it was handed, proving the section-batched read and
     * the L74 window-reuse contract.
     */
    private static final class ParityReader implements OldStateReader {

        int calls;
        /** Length of every window buffer received (L74: one reused array). */
        int windowLength;
        /** False once any call received a different array instance. */
        boolean windowReused = true;
        /** Identity-keyed set of the window buffers the op handed out. */
        private final IdentityHashMap<BlockDescriptor[], Boolean> windows =
                new IdentityHashMap<>();

        @Override
        public void readSection(long sx, long sy, long sz, BlockDescriptor[] out) {
            calls++;
            windowLength = out.length;
            windows.put(out, Boolean.TRUE);
            if (windows.size() > 1) {
                windowReused = false;
            }
            long baseX = sx << 4;
            long baseY = sy << 4;
            long baseZ = sz << 4;
            int index = 0;
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        long sum = baseX + x + baseY + y + baseZ + z;
                        out[index++] = (sum & 1L) == 0L ? STONE : DIRT;
                    }
                }
            }
        }
    }

    /** Uniform-stone world: matches the plain-stone mask everywhere. */
    private static final class StoneReader implements OldStateReader {

        @Override
        public void readSection(long sx, long sy, long sz, BlockDescriptor[] out) {
            Arrays.fill(out, STONE);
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
        ReplaceOperation.register(registry);
        assertEquals(1, registered.size());
        assertEquals(ReplaceOperation.TYPE_ID, registered.get(0)[0]);
        assertEquals(ReplaceOperation.SCHEMA_VERSION, registered.get(0)[1]);
        // The registry flag the agreement check consumes (§6:693): replace
        // is NON_DETERMINISTIC — its patch depends on old world state
        // read through the caller's reader.
        assertEquals(Determinism.NON_DETERMINISTIC,
                registry.determinismOf(ReplaceOperation.TYPE_ID));
    }

    @Test
    void maskMatchesOnlyExactDescriptor() {
        ReplaceOperation op = new ReplaceOperation(STONE, GOLD,
                Selection.box(0, 0, 0, 15, 15, 15), 0L);
        assertTrue(op.matches(STONE));
        assertFalse(op.matches(DIRT));
        // Exact match includes every property (§33.12 v1): the plain mask
        // does NOT match a property-carrying stone, and a property-carrying
        // mask matches only that exact property set.
        ReplaceOperation propertyMask = new ReplaceOperation(
                BlockDescriptor.of("minecraft:stone", "snowy", "false"), GOLD,
                Selection.box(0, 0, 0, 15, 15, 15), 0L);
        assertFalse(op.matches(BlockDescriptor.of("minecraft:stone", "snowy", "false")));
        assertTrue(propertyMask.matches(
                BlockDescriptor.of("minecraft:stone", "snowy", "false")));
        assertFalse(propertyMask.matches(STONE));
        assertFalse(propertyMask.matches(
                BlockDescriptor.of("minecraft:stone", "snowy", "true")));
    }

    @Test
    void insideSectionSwapsMatchesOnly() {
        // Full-section INSIDE box over the parity world: exactly the
        // matching half swaps; the rest stays KEEP (local 0).
        ReplaceOperation op = new ReplaceOperation(STONE, GOLD,
                Selection.box(0, 0, 0, 15, 15, 15), 0L);
        Patch patch = op.toPatch(new ParityReader());
        assertEquals(1, patch.sections().size());
        SectionDelta section = patch.sections().get(0);
        int[] states = section.states();
        int writes = 0;
        for (int i = 0; i < states.length; i++) {
            int y = i >> 8;
            int z = (i >> 4) & 15;
            int x = i & 15;
            if (((x + y + z) & 1) == 0) {
                writes++;
                assertEquals(1, states[i], "position " + i + " must swap");
            } else {
                assertEquals(SectionDelta.KEEP, states[i],
                        "position " + i + " must keep");
            }
        }
        assertEquals(2048, writes, "parity split of 16^3 is exactly half");
    }

    @Test
    void noMatchYieldsEmptyPatchWithToOnlyTable() {
        // A mask that matches nothing writes nothing: the patch is empty
        // — but the table still carries {to} (the job no-ops downstream;
        // the policy gate is inherited by every op).
        ReplaceOperation op = new ReplaceOperation(
                BlockDescriptor.of("mymod:never_present"), GOLD,
                Selection.box(0, 0, 0, 31, 31, 31), 0L);
        Patch patch = op.toPatch(new ParityReader());
        assertTrue(patch.isEmpty());
        assertEquals(0, patch.sections().size());
        assertEquals(1, patch.descriptorTable().length);
        assertEquals("minecraft:gold_block", patch.descriptorTable()[0].name());
    }

    @Test
    void allMatchEqualsEquivalentFillPatch() {
        // Degenerate mask: uniform stone world + plain-stone mask matches
        // everywhere — the replace patch must be byte-identical to filling
        // the same target over the same selection (mask = "everything").
        Selection box = Selection.box(-17, 40, -8, 5, 77, 3);
        byte[] replaced = new ReplaceOperation(STONE, DIRT, box, 7L)
                .toPatch(new StoneReader()).serialize();
        byte[] filled = new FillOperation(DIRT, box, 7L).toPatch().serialize();
        assertArrayEquals(filled, replaced, "degenerate mask == fill");
    }

    @Test
    void sectionsFollowCanonicalOrder() {
        // 3×3×3 sections, every one with parity matches: patch order is
        // (y, z, x) — the canonical order §21.1 mandates.
        ReplaceOperation op = new ReplaceOperation(STONE, GOLD,
                Selection.box(0, 0, 0, 47, 47, 47), 0L);
        Patch patch = op.toPatch(new ParityReader());
        assertEquals(27, patch.sections().size());
        StringBuilder order = new StringBuilder();
        for (SectionDelta s : patch.sections()) {
            order.append(s.sectionY()).append(',')
                    .append(s.sectionZ()).append(',')
                    .append(s.sectionX()).append(';');
        }
        StringBuilder expected = new StringBuilder();
        for (int sy = 0; sy < 3; sy++) {
            for (int sz = 0; sz < 3; sz++) {
                for (int sx = 0; sx < 3; sx++) {
                    expected.append(sy).append(',').append(sz).append(',')
                            .append(sx).append(';');
                }
            }
        }
        assertEquals(expected.toString(), order.toString());
    }

    @Test
    void negativeCoordinateMembershipFidelity() {
        // Box wholly in negative coordinates across two section columns:
        // floor-division section indices, section-base local coords, and
        // the membership predicate must agree — every written position is
        // in-box AND mask-matching, and every such position is written.
        ReplaceOperation op = new ReplaceOperation(STONE, GOLD,
                Selection.box(-17, -59, -8, -14, -57, -5), 0L);
        Patch patch = op.toPatch(new ParityReader());
        assertFalse(patch.isEmpty());
        assertEquals(2, patch.sections().size(), "x spans two section columns");
        int writes = 0;
        for (SectionDelta s : patch.sections()) {
            assertTrue(s.sectionY() == -4 && s.sectionZ() == -1,
                    "y/z sections: " + s.sectionY() + "," + s.sectionZ());
            int[] states = s.states();
            for (int i = 0; i < states.length; i++) {
                int ax = (s.sectionX() << 4) + (i & 15);
                int ay = (s.sectionY() << 4) + ((i >> 8) & 15);
                int az = (s.sectionZ() << 4) + ((i >> 4) & 15);
                boolean inBox = ax >= -17 && ax <= -14 && ay >= -59 && ay <= -57
                        && az >= -8 && az <= -5;
                boolean stone = ((ax + ay + az) & 1L) == 0L;
                if (inBox && stone) {
                    writes++;
                    assertEquals(1, states[i], "pos " + ax + "," + ay + "," + az);
                } else {
                    assertEquals(SectionDelta.KEEP, states[i],
                            "pos " + ax + "," + ay + "," + az);
                }
            }
        }
        int expected = 0;
        for (int ax = -17; ax <= -14; ax++) {
            for (int ay = -59; ay <= -57; ay++) {
                for (int az = -8; az <= -5; az++) {
                    if (((ax + ay + az) & 1L) == 0L) {
                        expected++;
                    }
                }
            }
        }
        assertEquals(expected, writes, "written count == matching in-box count");
    }

    @Test
    void readerIsCalledOncePerNonOutsideSectionWithReusedWindow() {
        // Sphere: bbox corners classify OUTSIDE and are never read; every
        // non-OUTSIDE section reads exactly once; the window buffer is one
        // array instance reused across all calls (L74 — no per-section
        // allocation beyond fill's refs).
        Selection sphere = Selection.sphere(8, 8, 8, 20);
        ParityReader reader = new ParityReader();
        new ReplaceOperation(STONE, GOLD, sphere, 0L).toPatch(reader);
        int[] visited = new int[1];
        sphere.forEachSection((sx, sy, sz, cls) -> {
            if (cls != Selection.SectionClass.OUTSIDE) {
                visited[0]++;
            }
        });
        assertTrue(visited[0] > 0);
        assertEquals(visited[0], reader.calls, "one read per non-OUTSIDE section");
        assertTrue(reader.windowReused, "window buffer must be reused across sections");
        assertEquals(SectionDelta.SECTION_VOLUME, reader.windowLength);
    }

    @Test
    void byteDeterminismAndSeedIndependence() {
        ReplaceOperation op = new ReplaceOperation(STONE, GOLD,
                Selection.box(-17, 40, -8, 5, 77, 3), 1L);
        byte[] a = op.toPatch(new ParityReader()).serialize();
        byte[] b = op.toPatch(new ParityReader()).serialize();
        assertArrayEquals(a, b, "same op over the same world -> identical bytes");
        // The seed is recorded for the operation record (§20.4) but unused
        // by the v1 exact-match mask — changing it changes nothing
        // (fill precedent).
        byte[] otherSeed = new ReplaceOperation(STONE, GOLD,
                Selection.box(-17, 40, -8, 5, 77, 3), 2L)
                .toPatch(new ParityReader()).serialize();
        assertArrayEquals(a, otherSeed, "v1 replace is seed-independent");
        // The artifact survives the wire round trip byte-exactly.
        Patch parsed = Patch.parse(a);
        assertArrayEquals(a, parsed.serialize(), "wire round trip");
    }
}
