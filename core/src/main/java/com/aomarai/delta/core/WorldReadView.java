package com.aomarai.delta.core;

/**
 * Read-only view of block state ids (§hard rule 1: core is pure — no
 * Minecraft imports, no game types in core).
 *
 * <p>Kernel signatures use primitive arrays with explicit lengths only.
 * Every array argument carries its own explicit length; callers validate
 * length before any access or allocation (§hard rule 4).</p>
 */
public interface WorldReadView {

    /**
     * Reads block state ids for {@code length} packed positions into
     * {@code out[0..length-1]}.
     *
     * <p>{@code length} is capped before any access (§hard rule 4).</p>
     * <p>Reads outside the declared read set are poisoned by the harness
     * (§hard rule 5).</p>
     *
     * @param packedPositions positions packed into longs (§performance).
     * @param length          explicit number of positions to read.
     * @param out             destination array, at least {@code length} slots.
     */
    void readStates(long[] packedPositions, int length, int[] out);
}
