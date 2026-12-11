package com.aomarai.delta.server;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.SectionDelta;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;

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
 * <p>Unloaded sections are refused, not read: the production adapter
 * answers {@link DescriptorAt#isSectionLoaded} with chunk presence, and
 * an unloaded section cannot be verified — the apply job force-loads
 * chunks and would clobber whatever is actually there, so a recorded air
 * after-state must never pass vacuously against an unloaded column
 * (#61 review, CL-6). Server thread only (hard rule 3): the check runs
 * once per undo batch at command time.
 */
final class UndoConflictCheck {

    /**
     * The current-world side of the check: the descriptor at a position,
     * and whether the chunk column holding a section is loaded.
     */
    interface DescriptorAt {
        /**
         * The current descriptor at {@code pos}. The position is transient
         * (a reused scratch) — adapters must not retain it.
         */
        BlockDescriptor descriptorAt(BlockPos pos);

        /**
         * Whether the chunk column holding section ({@code sectionX},
         * {@code sectionZ}) is loaded (#61 review): an unloaded section is
         * unverifiable, so the check refuses instead of reading a vacuous
         * air — the apply job force-loads chunks and would clobber
         * whatever is actually there (CL-6).
         */
        boolean isSectionLoaded(int sectionX, int sectionZ);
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
        // Worst case every local of a section changed: one scratch pair
        // plus one reused position across all sections — no allocation in
        // the scan loop (AGENTS.md inner-loop budget, #61 review).
        int[] positions = new int[SectionDelta.SECTION_VOLUME];
        long[] afterHashes = new long[SectionDelta.SECTION_VOLUME];
        MutableBlockPos pos = new MutableBlockPos();
        for (int s = 0; s < fingerprints.size(); s++) {
            InverseCapture.SectionFingerprint stored = fingerprints.get(s);
            if (!current.isSectionLoaded(stored.sectionX(), stored.sectionZ())) {
                // Unverifiable region: refuse rather than read a vacuous
                // air — the job would force-load and clobber it (CL-6).
                return Optional.of(stored);
            }
            int[] locals = sections.get(s).states();
            int baseX = stored.sectionX() << 4;
            int baseY = stored.sectionY() << 4;
            int baseZ = stored.sectionZ() << 4;
            int fill = 0;
            for (int i = 0; i < locals.length; i++) {
                if (locals[i] == SectionDelta.KEEP) {
                    continue;
                }
                pos.set(baseX + (i & 15), baseY + ((i >> 8) & 15), baseZ + ((i >> 4) & 15));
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
