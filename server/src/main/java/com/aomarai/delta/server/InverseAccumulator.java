package com.aomarai.delta.server;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

/**
 * Collects the inverse of one edit as {@link OpJob} applies it (§8.1, §4.1
 * step 4: record the inverse as each unit is applied). Old states exist
 * only at apply time, so the accumulator records, per written position:
 * the old descriptor (inverse-patch material), the block-entity blob when
 * the position holds one (§8.1; §12 M3 exit: undo restores exact state
 * including block entities), and the after-state hash material for the
 * per-section conflict fingerprint (§8.3).
 *
 * <p>No-op writes never reach {@link #recordChange} — the caller skips
 * them (AGENTS.md: exclude no-op writes so inverse patches stay small).
 *
 * <p>Server thread only (hard rule 3): one accumulator per job, single
 * writer. Fingerprints and inverse sections are index-aligned: sections
 * with no recorded changes appear in neither (§20.3 identity).
 */
final class InverseAccumulator {

    /** Fixed mixing origin for fingerprints — ASCII DLPT (hard rule 5:
     * deterministic fixed arithmetic, no clocks or environment values). */
    private static final long FINGERPRINT_ORIGIN = 0x444C544BL;

    private final Patch patch;

    private final List<Patch.OldStates> oldStates = new ArrayList<>();
    private final List<InverseCapture.SectionFingerprint> fingerprints = new ArrayList<>();
    private final LinkedHashMap<BlockPos, CompoundTag> blockEntities = new LinkedHashMap<>();
    private long blocksChanged;

    // Live buffers for the section between beginSection and endSection.
    private int[] changedLocals = new int[16];
    private BlockDescriptor[] oldDescriptors = new BlockDescriptor[16];
    private long[] afterHashes = new long[16];
    private int fill;
    private boolean open;
    private int openX;
    private int openY;
    private int openZ;

    InverseAccumulator(Patch patch) {
        this.patch = patch;
    }

    /** Opens a forward section (§4.2: one section = one atomic unit). */
    void beginSection(SectionDelta unit) {
        open = true;
        fill = 0;
        openX = unit.sectionX();
        openY = unit.sectionY();
        openZ = unit.sectionZ();
    }

    /**
     * Commits one written position to the open section's old-state
     * material. Call AFTER the position's write succeeded — a failed
     * {@code setBlock} must not poison the partial inverse — with
     * snapshots taken BEFORE it: the old descriptor and the block-entity
     * blob read from the pre-write state (the flags-0 write path removes
     * the old entity).
     *
     * @param positionIndex   local index within the open section
     *     ({@code (ly << 8) | (lz << 4) | lx})
     * @param pos             the absolute position (block-entity map key)
     * @param oldDescriptor   the descriptor of the state being overwritten
     * @param afterDescriptor the exact descriptor of the resolved target
     *     state — the §8.3 fingerprint material, complete even when the
     *     patch's own descriptor omitted properties
     * @param blockEntityBlob the position's block-entity NBT, or null when
     *     the position holds none
     */
    void recordChange(int positionIndex, BlockPos pos, BlockDescriptor oldDescriptor,
            BlockDescriptor afterDescriptor, CompoundTag blockEntityBlob) {
        if (fill == changedLocals.length) {
            int grown = changedLocals.length * 2;
            changedLocals = Arrays.copyOf(changedLocals, grown);
            oldDescriptors = Arrays.copyOf(oldDescriptors, grown);
            afterHashes = Arrays.copyOf(afterHashes, grown);
        }
        changedLocals[fill] = positionIndex;
        oldDescriptors[fill] = oldDescriptor;
        afterHashes[fill] = afterDescriptor.hashCode();
        if (blockEntityBlob != null) {
            blockEntities.put(pos.immutable(), blockEntityBlob);
        }
        fill++;
    }

    /**
     * Closes the open section: fingerprint plus old-state material, in
     * forward-section order. Zero-change sections contribute no inverse
     * section and no fingerprint (both stay index-aligned with the
     * inverse patch).
     */
    void endSection() {
        if (!open) {
            return; // idempotent: build() closes an interrupted section
        }
        open = false;
        oldStates.add(new Patch.OldStates(Arrays.copyOf(changedLocals, fill),
                Arrays.copyOf(oldDescriptors, fill)));
        if (fill > 0) {
            long h = sectionFingerprint(changedLocals, fill, afterHashes);
            fingerprints.add(new InverseCapture.SectionFingerprint(openX, openY, openZ, h));
            blocksChanged += fill;
        }
    }

    /**
     * The §8.3 section fingerprint from per-position material: changed
     * locals in write (ascending-index) order, each mixed with its
     * after-state descriptor hash. Shared by capture ({@link #endSection})
     * and the undo conflict pre-check ({@link UndoConflictCheck}, #61) so
     * the two sides can never drift — a fingerprint recomputed over
     * unchanged-world material is exactly the stored one.
     */
    static long sectionFingerprint(int[] changedLocals, int len, long[] afterHashes) {
        long h = FINGERPRINT_ORIGIN;
        for (int k = 0; k < len; k++) {
            h = h * 31 + changedLocals[k];
            h = h * 31 + afterHashes[k];
        }
        return h;
    }

    /**
     * Finalizes the capture. Closes a section left open by a mid-apply
     * failure — its recorded changes are exactly the positions written
     * before the failure, a valid partial inverse — and pads sections that
     * were never reached, so the material aligns with the forward patch's
     * section order (§8.1).
     */
    InverseCapture build(long requestId) {
        endSection();
        while (oldStates.size() < patch.sections().size()) {
            oldStates.add(new Patch.OldStates(new int[0], new BlockDescriptor[0]));
        }
        return new InverseCapture(requestId, Patch.invert(patch, oldStates), fingerprints,
                blockEntities, blocksChanged);
    }
}
