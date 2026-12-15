package com.aomarai.delta.core;

/**
 * The block classification vocabulary (§23.2, §33.3): what addons
 * register, what the server policy consumes, and what placement modes
 * consult when deciding how to place a block (§33.8, #126).
 *
 * <p>Conservative default reading (§33.3): "air variants, internal
 * helper blocks, blocks with no item and no way to place them,
 * command-style blocks" classify as {@link #TECHNICAL} and are denied
 * by the default server policy. Enforcement itself is rules
 * ({@link BlockPolicy}) — classification is metadata the consumers
 * interpret; the vocabulary is deliberately this small.
 */
public enum BlockClass {

    /** Ordinary placeable block — no special handling anywhere. */
    SAFE,

    /** Placeable, but the placement deserves attention (§33.8 modes may gate it). */
    CONDITIONALLY_SAFE,

    /** Dangerous or disruptive to place; policy may deny or gate it (§33.9). */
    UNSAFE,

    /**
     * Should not normally appear: air variants, internal helpers,
     * blocks with no item and no way to place them, command-style
     * blocks (§33.3). Hidden by default in the UI; denied by default in
     * policy.
     */
    TECHNICAL
}
