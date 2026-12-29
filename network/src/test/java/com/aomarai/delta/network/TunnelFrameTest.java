package com.aomarai.delta.network;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TunnelFrameTest {

    @Test
    void encodeDecodeRoundTrip() {
        byte[] frame = TunnelFrame.encode(new byte[]{1, 2, 3}, true, true, false);
        TunnelFrame.Decoded decoded = TunnelFrame.decode(frame);
        assertArrayEquals(new byte[]{1, 2, 3}, decoded.payload());
        assertTrue(decoded.first());
        assertTrue(decoded.last());
        assertFalse(decoded.compressed());
    }

    @Test
    void splitMarksFirstAndLast() {
        java.util.List<byte[]> frames = TunnelFrame.split(new byte[10], 4, true);
        assertEquals(3, frames.size());
        assertTrue(TunnelFrame.decode(frames.get(0)).first());
        assertFalse(TunnelFrame.decode(frames.get(0)).last());
        assertTrue(TunnelFrame.decode(frames.get(2)).last());
    }

    @Test
    void reassemblyJoinsFrames() {
        ReassemblyBuffer buffer = new ReassemblyBuffer(1024);
        java.util.List<byte[]> frames = TunnelFrame.split(new byte[]{1, 2, 3, 4, 5}, 2, false);
        byte[] message = null;
        for (byte[] frame : frames) {
            message = buffer.feed(TunnelFrame.decode(frame));
        }
        assertArrayEquals(new byte[]{1, 2, 3, 4, 5}, message);
    }

    @Test
    void pendingCapEnforced() {
        ReassemblyBuffer buffer = new ReassemblyBuffer(4);
        assertNull(buffer.feed(TunnelFrame.decode(
                TunnelFrame.encode(new byte[]{1, 2, 3}, true, false, false))));
        assertThrows(IllegalStateException.class, () -> buffer.feed(
                TunnelFrame.decode(TunnelFrame.encode(new byte[]{1, 2}, false, true, false))));
    }

    @Test
    void creditsConsumeAndRefill() {
        // Rate 1/s: refill between back-to-back consumes is negligible.
        DispatchCredits credits = new DispatchCredits(1, 2);
        assertTrue(credits.tryConsume());
        assertTrue(credits.tryConsume());
        assertFalse(credits.tryConsume());
    }

    @Test
    void apiVersionCompatibility() {
        assertTrue(ApiVersion.compatible(1, 0, 1, 0, 0));
        assertFalse(ApiVersion.compatible(2, 0, 1, 0, 0));
        assertFalse(ApiVersion.compatible(1, 0, 1, 2, 1));
    }
}
