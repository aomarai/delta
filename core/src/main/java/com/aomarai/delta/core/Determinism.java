package com.aomarai.delta.core;

/**
 * An operation's determinism class (§6 :693; AGENTS L50: every registered
 * operation declares its determinism). The class decides how the §6.1
 * dev-build agreement check treats the operation's preview: a
 * {@link #DETERMINISTIC} op's preview hash must equal the committed patch's
 * hash (§5.3 — "the preview and the server use the same seed"), while a
 * {@link #NON_DETERMINISTIC} op's preview is an approximation the UI says
 * so about — never compared, never reported as a mismatch.
 */
public enum Determinism {

    /**
     * The result depends only on (parameters, selection, seed) — fill is
     * the v1 instance (§21.9: identical inputs are golden-hash stable,
     * regardless of seed or JVM).
     */
    DETERMINISTIC,

    /**
     * The result also depends on world state or unstated randomness. The
     * preview shows only an approximation and the UI says so (§6 :693).
     */
    NON_DETERMINISTIC
}
