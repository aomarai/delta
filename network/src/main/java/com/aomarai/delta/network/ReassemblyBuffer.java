package com.aomarai.delta.network;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * Per-player reassembly (M13, #240): accumulates frames into
 * complete messages, with a pending-size cap — a hostile sender
 * cannot grow the buffer unboundedly. A new FIRST frame resets
 * any partial message.
 */
@NullMarked
public final class ReassemblyBuffer {

    private final int maxPendingBytes;
    private final List<byte[]> chunks = new ArrayList<>();
    private int pendingBytes;

    public ReassemblyBuffer(int maxPendingBytes) {
        if (maxPendingBytes < 1) {
            throw new IllegalArgumentException("maxPendingBytes must be >= 1");
        }
        this.maxPendingBytes = maxPendingBytes;
    }

    /**
     * Feed one frame. Returns the reassembled message when the
     * LAST frame arrives, or null while incomplete. Throws
     * IllegalStateException when the pending cap is exceeded.
     */
    public byte[] feed(TunnelFrame.Decoded frame) {
        if (frame.first()) {
            chunks.clear();
            pendingBytes = 0;
        }
        if (pendingBytes + frame.payload().length > maxPendingBytes) {
            throw new IllegalStateException("pending cap exceeded: " + maxPendingBytes);
        }
        chunks.add(frame.payload());
        pendingBytes += frame.payload().length;
        if (!frame.last()) {
            return null;
        }
        int total = pendingBytes;
        byte[] out = new byte[total];
        int offset = 0;
        for (byte[] chunk : chunks) {
            System.arraycopy(chunk, 0, out, offset, chunk.length);
            offset += chunk.length;
        }
        chunks.clear();
        pendingBytes = 0;
        return out;
    }

    public int pendingBytes() {
        return pendingBytes;
    }
}
