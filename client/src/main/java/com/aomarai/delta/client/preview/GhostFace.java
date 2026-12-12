package com.aomarai.delta.client.preview;

/**
 * One visible ghost face (§5.2 steps 1–2): the block at ({@code x, y, z})
 * shows a face on {@code direction}'s boundary. Pure data — handed from
 * the client thread (the world reads happen there) to the worker thread
 * (mesh build) inside an immutable snapshot, never as live game state
 * (§hard rule 3).
 */
public record GhostFace(long x, long y, long z, GhostDirection direction) {
}
