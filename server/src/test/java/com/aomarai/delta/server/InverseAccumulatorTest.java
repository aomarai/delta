package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

/**
 * Inverse-accumulator unit tests (#59): pure descriptor-level capture — no
 * registry bootstrap, no level. NBT and BlockPos are standalone, so the
 * accumulator logic runs unbootstrapped; the MC boundary
 * (BlockStateResolver.descriptorOf, block-entity snapshots) is exercised by
 * the e2e harness, and the core-side inverse laws live in CorePropertyTest.
 */
class InverseAccumulatorTest {

    private static final BlockDescriptor GOLD = BlockDescriptor.of("minecraft:gold_block");
    private static final BlockDescriptor DIRT = BlockDescriptor.of("minecraft:dirt");

    /** One-section patch at (2, -4, 3) changing locals 0, 1 and 1&lt;&lt;8. */
    private static Patch goldPatch() {
        int[] refs = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(refs, -1);
        refs[0] = 0;
        refs[1] = 0;
        refs[1 << 8] = 0;
        return Patch.of(new BlockDescriptor[] {GOLD},
                List.of(SectionDelta.fromDescriptorRefs(2, -4, 3, refs)));
    }

    /** Absolute position of local index i in goldPatch's section (the
     * applyUnit mapping: {@code (ly << 8) | (lz << 4) | lx}). */
    private static BlockPos posAt(int i) {
        return new BlockPos((2 << 4) + (i & 15), (-4 << 4) + ((i >> 8) & 15),
                (3 << 4) + ((i >> 4) & 15));
    }

    private static CompoundTag tag(int marker) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("delta-test", marker);
        return tag;
    }

    @Test
    void recordsOldStatesBlobsAndFingerprints() {
        Patch p = goldPatch();
        int[] changed = {0, 1, 1 << 8};
        InverseCapture built = capture(p, changed);

        assertEquals(7L, built.requestId());
        assertEquals(3L, built.blocksChanged());
        assertEquals(1, built.fingerprints().size());
        assertEquals(2, built.fingerprints().get(0).sectionX());
        assertEquals(-4, built.fingerprints().get(0).sectionY());
        assertEquals(3, built.fingerprints().get(0).sectionZ());
        assertEquals(3, built.blockEntities().size());
        for (int k = 0; k < changed.length; k++) {
            CompoundTag captured = built.blockEntities().get(posAt(changed[k]).immutable());
            assertEquals(k, captured.getIntOr("delta-test", -1)); // payload, not just keys
        }
        // The inverse restores DIRT at exactly the changed positions.
        assertEquals(1, built.inverse().sections().size());
        SectionDelta inv = built.inverse().sections().get(0);
        int[] invStates = inv.states();
        int[] invLocals = inv.localToDescriptor();
        BlockDescriptor[] invTable = built.inverse().descriptorTable();
        int invChanged = 0;
        for (int i = 0; i < invStates.length; i++) {
            if (invStates[i] == SectionDelta.KEEP) {
                continue;
            }
            invChanged++;
            assertEquals(DIRT, invTable[invLocals[invStates[i]]], "position " + i);
        }
        assertEquals(3, invChanged);
        // Determinism: an identical second capture produces identical bytes
        // and fingerprints (hard rule 5).
        InverseCapture again = capture(p, changed);
        assertEquals(built.fingerprints().get(0).fingerprint(),
                again.fingerprints().get(0).fingerprint());
        assertArrayEquals(built.inverse().serialize(), again.inverse().serialize());
    }

    @Test
    void nullBlobIsNotRecorded() {
        Patch p = goldPatch();
        InverseAccumulator acc = new InverseAccumulator(p);
        acc.beginSection(p.sections().get(0));
        acc.recordChange(0, posAt(0), DIRT, GOLD, null);
        acc.endSection();
        InverseCapture built = acc.build(1L);
        assertTrue(built.blockEntities().isEmpty());
        assertEquals(1L, built.blocksChanged());
    }

    @Test
    void interruptedSectionIsClosedByBuild() {
        // A mid-apply failure leaves the section open: build() closes it
        // with exactly the positions written before the failure.
        Patch p = goldPatch();
        InverseAccumulator acc = new InverseAccumulator(p);
        acc.beginSection(p.sections().get(0));
        acc.recordChange(0, posAt(0), DIRT, GOLD, null);
        acc.recordChange(1, posAt(1), DIRT, GOLD, null);
        InverseCapture built = acc.build(2L);
        assertEquals(2L, built.blocksChanged());
        assertEquals(1, built.inverse().sections().size());
    }

    @Test
    void unreachedSectionsArePaddedInOrder() {
        // Two-section patch; section A records one change and section B is
        // never begun: build() pads so the old-state material stays aligned
        // with the forward order, and B contributes no inverse section.
        int[] refsA = new int[SectionDelta.SECTION_VOLUME];
        int[] refsB = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(refsA, -1);
        Arrays.fill(refsB, -1);
        refsA[5] = 0;
        refsB[7] = 0;
        Patch p = Patch.of(new BlockDescriptor[] {GOLD},
                List.of(SectionDelta.fromDescriptorRefs(0, 0, 0, refsA),
                        SectionDelta.fromDescriptorRefs(0, 0, 1, refsB)));
        InverseAccumulator acc = new InverseAccumulator(p);
        acc.beginSection(p.sections().get(0));
        acc.recordChange(5, new BlockPos(5, 0, 0), DIRT, GOLD, null);
        acc.endSection();
        InverseCapture built = acc.build(3L);
        assertEquals(1L, built.blocksChanged());
        assertEquals(1, built.fingerprints().size());
        assertEquals(1, built.inverse().sections().size());
        assertEquals(0, built.inverse().sections().get(0).sectionZ());
    }

    private static InverseCapture capture(Patch p, int[] changed) {
        InverseAccumulator acc = new InverseAccumulator(p);
        acc.beginSection(p.sections().get(0));
        for (int k = 0; k < changed.length; k++) {
            acc.recordChange(changed[k], posAt(changed[k]), DIRT, GOLD, tag(k));
        }
        acc.endSection();
        return acc.build(7L);
    }
}
