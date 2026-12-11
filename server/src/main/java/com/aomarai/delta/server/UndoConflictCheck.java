package com.aomarai.delta.server;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.SectionDelta;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;

/**
 * The §8.3 conflict pre-check for undo (#61): before an entry's inverse is
 * submitted, its stored per-section fingerprints — cheap hashes of the
 * expected after-state at every position the edit changed — are
 * recomputed against the current world. Match: undo cleanly. Mismatch:
 * someone changed the region, and the undo is refused with the typed
 * {@link com.aomarai.delta.core.ErrorCode#E_CONFLICT} instead of silently
 * clobbering the newer state. §8.3's interactive partial/force/cancel
 * choices are client-side UX; the M3 server refuses (CL-6).
 *
 * <p>Pure by design: the world side arrives through {@link DescriptorAt}
 * instead of a {@code Level}, so the whole decision — index alignment,
 * local unpacking, fingerprint mixing — is unit-testable without a
 * registry or a world (§21.9), and the production adapter is one line
 * ({@code pos -> BlockStateResolver.descriptorOf(level.getBlockState(pos))}).
 * The mixing lives in {@link InverseAccumulator#sectionFingerprint} — the
 * same code that produced the stored fingerprints, so the two sides
 * cannot drift.
 *
 * <p>Index alignment: {@link InverseCapture#fingerprints()} and the
 * inverse patch's sections are built in the same ascending section order
 * and skip empty sections identically (§20.3 identity), so fingerprint k
 * describes inverse section k. Local unpacking mirrors {@code OpJob}'s
 * write-order mapping: {@code lx = i & 15}, {@code lz = (i >> 4) & 15},
 * {@code ly = (i >> 8) & 15} within the section origin.
 *
 * <p>An unloaded chunk reads as air through the production adapter, which
 * mismatches the recorded after-state and refuses the undo — a region
 * that cannot be verified is a region not undone (§8.3 covers it as
 * "someone else changed the region"). Server thread only (hard rule 3):
 * the check runs once per undo batch at command time.
 */
final class UndoConflictCheck {

    /** The current-world side of the check: the descriptor at a position. */
    interface DescriptorAt {
        BlockDescriptor descriptorAt(BlockPos pos);
    }

    private UndoConflictCheck() {}

    /**
     * The first entry section whose recomputed fingerprint differs from
     * the recorded one, or empty when every section still matches the
     * world.
     */
    static Optional<InverseCapture.SectionFingerprint> firstMismatch(
            InverseCapture capture, DescriptorAt current) {
        List<SectionDelta> sections = capture.inverse().sections();
        List<InverseCapture.SectionFingerprint> fingerprints = capture.fingerprints();
        // Worst case every local of a section changed: one scratch pair,
        // reused across sections — no per-section allocation.
        int[] positions = new int[SectionDelta.SECTION_VOLUME];
        long[] afterHashes = new long[SectionDelta.SECTION_VOLUME];
        for (int s = 0; s < fingerprints.size(); s++) {
            InverseCapture.SectionFingerprint stored = fingerprints.get(s);
            int[] locals = sections.get(s).states();
            int baseX = stored.sectionX() << 4;
            int baseY = stored.sectionY() << 4;
            int baseZ = stored.sectionZ() << 4;
            int fill = 0;
            for (int i = 0; i < locals.length; i++) {
                if (locals[i] == SectionDelta.KEEP) {
                    continue;
                }
                BlockPos pos = new BlockPos(baseX + (i & 15), baseY + ((i >> 8) & 15),
                        baseZ + ((i >> 4) & 15));
                positions[fill] = i;
                afterHashes[fill] = current.descriptorAt(pos).hashCode();
                fill++;
            }
            long recomputed = InverseAccumulator.sectionFingerprint(positions, fill, afterHashes);
            if (recomputed != stored.fingerprint()) {
                return Optional.of(stored);
            }
        }
        return Optional.empty();
    }
}
