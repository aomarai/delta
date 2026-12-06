package com.aomarai.delta.core;

/**
 * Sink accepting patch deltas (§ADR-02 canonical patch form).
 *
 * <p>Mutation happens on the server thread only (§hard rule 3). Never
 * write to chunks from a worker thread.</p>
 */
public interface PatchSink {

    /**
     * Applies a section delta: {@code length} packed positions paired with
     * replacement state ids. Reserved entry {@code 0} means KEEP (§data
     * model); it is distinct from air.
     */
    void applySectionDelta(long[] packedPositions, int length, int[] replacementStates);
}
