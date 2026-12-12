package com.aomarai.delta.client.preview;

import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import java.util.function.BiPredicate;

/**
 * Changed/unknown counts for a preview patch (§5.2 step 1, §5.3): walks
 * every non-KEEP position of the patch in canonical section order and
 * classifies each — unknown when the world view cannot answer for it
 * (chunk not loaded client-side, §5.3), changed when the current state
 * differs from the target. Pure and generic: unit-testable without any
 * registry bootstrap; the production binding (interned BlockState
 * identity) stays thin in the overlay.
 *
 * <p>Per-section allocation is the {@link SectionDelta#states()} copy
 * (the core contract — there is no raw accessor); recomputation is
 * event-driven (§5.2 step 5), not per-frame, so this stays outside the
 * per-frame allocation rule (AGENTS L74).
 */
public final class PreviewCounts {

    private PreviewCounts() {}

    /** Changed and unknown counts — the §5.2 Level 3 readout data. */
    public record Counts(long changed, long unknown) {}

    /**
     * Walks the patch and counts positions whose current state differs
     * from {@code target} (changed) and positions the world view cannot
     * answer (unknown, §5.3 — an unloaded chunk column, or a y outside
     * the dimension's build extent, §21.2). Positions are decoded from
     * the section base in the canonical order (§21.1: y-major, x-minor —
     * {@code (ly << 8) | (lz << 4) | lx}).
     *
     * @param sameState state identity test (production: interned
     *     BlockState reference equality)
     */
    public static <S> Counts count(Patch patch, PreviewWorldReader<S> reader,
            S target, BiPredicate<S, S> sameState) {
        long changed = 0;
        long unknown = 0;
        for (SectionDelta section : patch.sections()) {
            int[] locals = section.states();
            long baseX = (long) section.sectionX() << 4;
            long baseY = (long) section.sectionY() << 4;
            long baseZ = (long) section.sectionZ() << 4;
            for (int i = 0; i < locals.length; i++) {
                if (locals[i] == SectionDelta.KEEP) {
                    continue;
                }
                // Canonical packing (§21.1): (ly << 8) | (lz << 4) | lx —
                // y in bits 8-11, z in bits 4-7, x in bits 0-3.
                long x = baseX + (i & 15);
                long y = baseY + ((i >> 8) & 15);
                long z = baseZ + ((i >> 4) & 15);
                if (!reader.isLoaded(x, y, z)) {
                    unknown++;
                    continue;
                }
                if (!sameState.test(reader.stateAt(x, y, z), target)) {
                    changed++;
                }
            }
        }
        return new Counts(changed, unknown);
    }
}
