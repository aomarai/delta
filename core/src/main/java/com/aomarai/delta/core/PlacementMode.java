package com.aomarai.delta.core;

import java.util.Locale;
import java.util.Optional;

/**
 * Placement mode (§33.8) — how a forward op materializes block states at
 * apply time. Server policy, resolved at plan time (submit = use time,
 * #47 pattern): the mode never enters op identity (§50 — type id, schema
 * version, parameters, selection, seed), so flipping a mode changes no op
 * hash and no wire format. Agreement (#109) stays world-independent
 * because modes only affect APPLY-time materialization — the same class
 * of world reads as inverse capture (§8.1) — and the op's declared read
 * set stays empty ({@code FillOperation.declaredReadSet}): the contract
 * covers patch computation and preview agreement, not materialization.
 *
 * <p>Resolution (§33.8): a per-block override (config
 * {@code blocks.policy_overrides} entry {@code <selector>=MODE:<name>})
 * wins over the global default ({@code blocks.placement_mode}); no match
 * is the global default. Undo never uses a mode (§8.1): an inverse
 * restores the captured states exactly — raw by construction.
 *
 * <ul>
 *   <li>{@link #RAW} — write the resolved target state exactly, flags 0.
 *       The default: byte-identical to pre-#126 behavior, deterministic,
 *       and protection-compatible (no neighbor reactions).</li>
 *   <li>{@link #SMART} — ask the block's placement hook for its context
 *       state (facing, clicked face, waterlogging, connection shapes),
 *       simulated from the world around the target position, then merge
 *       with the op's declared descriptor via the deviation rule
 *       ({@code BlockStateResolver.applySmart}). A hook that returns null
 *       or throws isolates the cell (§33.7): skipped, logged once per id,
 *       the job continues.</li>
 *   <li>{@link #STRICT_EVENTS} — raw placement plus per-block neighbor
 *       events ({@code Block.UPDATE_NEIGHBORS} flags), so protection mods
 *       and redstone see every write (§33.8 "strict events"). This mode
 *       subsumes the §26.1 sketch's {@code apply.strict_events} boolean:
 *       one enum value, one behavior, no second knob (§33.8's mode table
 *       lists "raw or smart placement plus per-block event firing" — the
 *       raw base is the predictable, protection-compatible choice).</li>
 * </ul>
 */
public enum PlacementMode {

    /** Write the resolved target state exactly; flags 0 (§33.8 default). */
    RAW,

    /** Context-simulated placement through the block's own hook (§33.8). */
    SMART,

    /** Raw placement with per-block neighbor events (§33.8 strict). */
    STRICT_EVENTS;

    /** Case-insensitive parse of a mode name; empty when unknown (§26.1). */
    public static Optional<PlacementMode> parse(String name) {
        try {
            return Optional.of(valueOf(name.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
