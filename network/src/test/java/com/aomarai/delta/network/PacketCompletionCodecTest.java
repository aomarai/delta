package com.aomarai.delta.network;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class PacketCompletionCodecTest {

    @Test
    void fixAreaRoundTrips() {
        C2SFixArea msg = new C2SFixArea(7, 42L, 1, 2, 3, 4, 5, 6);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        C2SFixArea.CODEC.encode(buf, msg);
        C2SFixArea decoded = C2SFixArea.CODEC.decode(buf);
        assertEquals(msg, decoded);
    }

    @Test
    void requestChunkDataRoundTrips() {
        C2SRequestChunkData msg = new C2SRequestChunkData(7, 9L, new long[]{1L, 2L}, new long[]{3L}, true);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        C2SRequestChunkData.CODEC.encode(buf, msg);
        C2SRequestChunkData decoded = C2SRequestChunkData.CODEC.decode(buf);
        assertEquals(msg.protocolVersion(), decoded.protocolVersion());
        assertEquals(msg.requestId(), decoded.requestId());
        assertArrayEquals(msg.blockEntities(), decoded.blockEntities());
        assertArrayEquals(msg.chunkSections(), decoded.chunkSections());
        assertTrue(decoded.sendBlockEntitiesInChunks());
    }

    @Test
    void editorWarningRoundTrips() {
        S2CEditorWarning msg = new S2CEditorWarning(7, 11L, "delta.warning.lod_region");
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        S2CEditorWarning.CODEC.encode(buf, msg);
        assertEquals(msg, S2CEditorWarning.CODEC.decode(buf));
    }
}
