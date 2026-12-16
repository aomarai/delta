package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Read-only view of old (pre-edit) world states for world-reading
 * operations (#150, §21.3 "replace reads old states"): section-batched
 * reads at the §21.2 palette-first granularity — one call per selection
 * section, every position of that section in one pass.
 *
 * <p>Implementations MUST fill every {@link SectionDelta#SECTION_VOLUME}
 * entry of {@code out} on each call, in the canonical storage layout
 * {@link SectionDelta} descriptor refs use: index
 * {@code ((y - baseY) << 8) | ((z - baseZ) << 4) | (x - baseX)} for the
 * section whose origin is {@code (baseX, baseY, baseZ) = (sx << 4,
 * sy << 4, sz << 4)}. Positions with no real block state (empty or
 * out-of-range sections) carry the air descriptor. Implementations run on
 * the caller's thread — the server-side implementation is server-thread
 * only (AGENTS hard rule 3).
 *
 * <p>This is deliberately not the scripting-sandbox {@link WorldReadView}
 * (state-id, position-batched, post-v1 §23.2): mask predicates compare
 * {@link BlockDescriptor}s (§data model — descriptors, never runtime ids),
 * so the reader speaks descriptors.
 */
@NullMarked
public interface OldStateReader {

    /**
     * Fills {@code out} with the old-state descriptor of every one of the
     * 4096 positions of section ({@code sx}, {@code sy}, {@code sz}).
     */
    void readSection(long sx, long sy, long sz, BlockDescriptor[] out);
}
