package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

/**
 * The §8.3 conflict pre-check for undo (#61): pure descriptor-level — no
 * registry bootstrap and no level, the world arrives through a
 * {@link UndoConflictCheck.DescriptorAt} adapter, so index alignment,
 * local unpacking, fingerprint agreement and the unloaded-section refusal
 * are unit-testable (§21.9); the Level adapter itself is proven by the
 * e2e harness (#62). The unchanged-world case also proves the shared
 * mixing cannot drift: fingerprints captured through {@link
 * InverseAccumulator} recompute exactly while the world still holds the
 * recorded after-states.
 */
class UndoConflictCheckTest {

    private static final BlockDescriptor BEFORE = BlockDescriptor.of("minecraft:dirt");
    private static final BlockDescriptor AFTER = BlockDescriptor.of("minecraft:stone");

    /** One-section forward patch at (1, 2, 3) changing locals 5 and 9. */
    private static Patch forwardPatch() {
        int[] refs = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(refs, -1);
        refs[5] = 0;
        refs[9] = 0;
        return Patch.of(new BlockDescriptor[] {AFTER},
                List.of(SectionDelta.fromDescriptorRefs(1, 2, 3, refs)));
    }

    /** Absolute position of local i — the applyUnit mapping ({@code OpJob}). */
    private static BlockPos posAt(int i) {
        return new BlockPos((1 << 4) + (i & 15), (2 << 4) + ((i >> 8) & 15),
                (3 << 4) + ((i >> 4) & 15));
    }

    /** Captures the forward edit through the accumulator. */
    private static InverseCapture capture() {
        Patch p = forwardPatch();
        InverseAccumulator acc = new InverseAccumulator(p);
        acc.beginSection(p.sections().get(0));
        acc.recordChange(5, posAt(5), BEFORE, AFTER, null);
        acc.recordChange(9, posAt(9), BEFORE, AFTER, null);
        acc.endSection();
        return acc.build(7L);
    }

    /**
     * Captures a two-section edit: local 5 in (1, 2, 3) and in (1, 2, 4) —
     * the same local index in different sections, so a mix-up between
     * section bases would move the queried positions.
     */
    private static InverseCapture twoSectionCapture() {
        int[] refs = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(refs, -1);
        refs[5] = 0;
        Patch p = Patch.of(new BlockDescriptor[] {AFTER},
                List.of(SectionDelta.fromDescriptorRefs(1, 2, 3, refs),
                        SectionDelta.fromDescriptorRefs(1, 2, 4, refs)));
        InverseAccumulator acc = new InverseAccumulator(p);
        acc.beginSection(p.sections().get(0));
        acc.recordChange(5, new BlockPos(21, 32, 48), BEFORE, AFTER, null);
        acc.endSection();
        acc.beginSection(p.sections().get(1));
        acc.recordChange(5, new BlockPos(21, 32, 64), BEFORE, AFTER, null);
        acc.endSection();
        return acc.build(9L);
    }

    @Test
    void unchangedWorldMatchesAndQueriesExactlyTheChangedPositions() {
        InverseCapture cap = capture();
        List<BlockPos> queried = new ArrayList<>();
        Optional<InverseCapture.SectionFingerprint> mismatch =
                UndoConflictCheck.firstMismatch(cap, new UndoConflictCheck.DescriptorAt() {
                    @Override
                    public BlockDescriptor descriptorAt(BlockPos pos) {
                        queried.add(pos.immutable()); // the scan reuses one scratch
                        return AFTER;
                    }

                    @Override
                    public boolean isSectionLoaded(int sectionX, int sectionZ) {
                        return true;
                    }
                });
        assertTrue(mismatch.isEmpty(), "recorded after-states still in the world");
        assertEquals(List.of(posAt(5), posAt(9)), queried); // ascending, exact positions
    }

    @Test
    void oneChangedPositionRefusesTheWholeUndo() {
        InverseCapture cap = capture();
        Optional<InverseCapture.SectionFingerprint> mismatch =
                UndoConflictCheck.firstMismatch(cap, new UndoConflictCheck.DescriptorAt() {
                    @Override
                    public BlockDescriptor descriptorAt(BlockPos pos) {
                        return pos.equals(posAt(9)) ? BEFORE : AFTER;
                    }

                    @Override
                    public boolean isSectionLoaded(int sectionX, int sectionZ) {
                        return true;
                    }
                });
        assertTrue(mismatch.isPresent());
        assertEquals(1, mismatch.get().sectionX());
        assertEquals(2, mismatch.get().sectionY());
        assertEquals(3, mismatch.get().sectionZ());
    }

    @Test
    void everySectionIsCheckedInAscendingOrder() {
        InverseCapture cap = twoSectionCapture();
        assertEquals(2, cap.fingerprints().size());
        List<BlockPos> queried = new ArrayList<>();
        assertTrue(UndoConflictCheck.firstMismatch(cap, new UndoConflictCheck.DescriptorAt() {
            @Override
            public BlockDescriptor descriptorAt(BlockPos pos) {
                queried.add(pos.immutable());
                return AFTER;
            }

            @Override
            public boolean isSectionLoaded(int sectionX, int sectionZ) {
                return true;
            }
        }).isEmpty());
        // Fingerprint k aligns with section k: each section's local 5 is
        // queried at its own base — (16+5, 32, 48) then (16+5, 32, 64).
        assertEquals(List.of(new BlockPos(21, 32, 48), new BlockPos(21, 32, 64)), queried);
    }

    @Test
    void aLaterSectionsMismatchNamesThatSection() {
        InverseCapture cap = twoSectionCapture();
        Optional<InverseCapture.SectionFingerprint> mismatch =
                UndoConflictCheck.firstMismatch(cap, new UndoConflictCheck.DescriptorAt() {
                    @Override
                    public BlockDescriptor descriptorAt(BlockPos pos) {
                        return pos.equals(new BlockPos(21, 32, 64)) ? BEFORE : AFTER;
                    }

                    @Override
                    public boolean isSectionLoaded(int sectionX, int sectionZ) {
                        return true;
                    }
                });
        assertTrue(mismatch.isPresent());
        assertEquals(1, mismatch.get().sectionX());
        assertEquals(2, mismatch.get().sectionY());
        assertEquals(4, mismatch.get().sectionZ()); // the second section named
    }

    @Test
    void anUnloadedSectionIsRefusedUnverifiable() {
        InverseCapture cap = capture(); // section (1, 2, 3); AFTER matches everywhere
        Optional<InverseCapture.SectionFingerprint> mismatch =
                UndoConflictCheck.firstMismatch(cap, new UndoConflictCheck.DescriptorAt() {
                    @Override
                    public BlockDescriptor descriptorAt(BlockPos pos) {
                        return AFTER;
                    }

                    @Override
                    public boolean isSectionLoaded(int sectionX, int sectionZ) {
                        return false; // the column is not loaded
                    }
                });
        // A recorded air after-state must not pass vacuously against an
        // unloaded column: the job would force-load and clobber it
        // (#61 review, CL-6).
        assertTrue(mismatch.isPresent());
        assertEquals(3, mismatch.get().sectionZ());
    }
}
