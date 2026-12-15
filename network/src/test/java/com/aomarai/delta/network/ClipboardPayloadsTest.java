package com.aomarai.delta.network;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.ErrorCode;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import org.junit.jupiter.api.Test;

/**
 * Codec round-trips for the clipboard-upload payloads (#136, §20.5) plus
 * the hostile-input cases the wire format must survive: truncation after
 * the trusted header fails soft into the malformed sentinel, unknown enum
 * ordinals reject softly, and the worst-case chunk stays inside the C2S
 * wire cap (§hard rule 4, AGENTS.md L78 — measured, not assumed).
 */
class ClipboardPayloadsTest {

    /** The internal format tag (§20.7); the wire carries the int only. */
    private static final int FORMAT_INTERNAL = 1;

    private static <T> T roundTrip(StreamCodec<FriendlyByteBuf, T> codec, T message) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        codec.encode(buf, message);
        return codec.decode(buf);
    }

    @Test
    void beginRoundTrips() {
        C2SClipboardBegin begin = new C2SClipboardBegin(
                DeltaProtocol.PROTOCOL_VERSION, 77L, 123456L, FORMAT_INTERNAL, 9876543210L);
        assertEquals(begin, roundTrip(C2SClipboardBegin.CODEC, begin));
        assertFalse(begin.malformed());
    }

    @Test
    void chunkRoundTrips() {
        C2SClipboardChunk chunk = new C2SClipboardChunk(
                DeltaProtocol.PROTOCOL_VERSION, 77L, 3, -12345, new byte[] {1, 2, 3, 4});
        C2SClipboardChunk copy = roundTrip(C2SClipboardChunk.CODEC, chunk);
        assertEquals(chunk.protocolVersion(), copy.protocolVersion());
        assertEquals(chunk.transferId(), copy.transferId());
        assertEquals(chunk.sequenceNumber(), copy.sequenceNumber());
        assertEquals(chunk.checksum(), copy.checksum());
        assertArrayEquals(chunk.data(), copy.data());
        assertFalse(copy.malformed());
    }

    @Test
    void endRoundTrips() {
        C2SClipboardEnd end = new C2SClipboardEnd(DeltaProtocol.PROTOCOL_VERSION, 77L);
        assertEquals(end, roundTrip(C2SClipboardEnd.CODEC, end));
    }

    @Test
    void statusRoundTripsEveryState() {
        for (ClipboardUploadStatus state : ClipboardUploadStatus.values()) {
            ErrorCode errorCode = state == ClipboardUploadStatus.REJECTED
                    ? ErrorCode.E_TOO_LARGE : null;
            S2CClipboardStatus status = new S2CClipboardStatus(
                    DeltaProtocol.PROTOCOL_VERSION, 5L, state, 100L, 42L, errorCode);
            assertEquals(status, roundTrip(S2CClipboardStatus.CODEC, status));
        }
    }

    @Test
    void beginDecodeIsTotalForTruncatedBody() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeVarInt(DeltaProtocol.PROTOCOL_VERSION);
        buf.writeVarLong(77L);
        // The trusted header decoded; the body is absent.
        C2SClipboardBegin decoded = C2SClipboardBegin.CODEC.decode(buf);
        assertTrue(decoded.malformed(), "declaredBytes sentinel marks the failure");
        assertEquals(77L, decoded.transferId(), "the correlation id survives");
        assertEquals(DeltaProtocol.PROTOCOL_VERSION, decoded.protocolVersion());
    }

    @Test
    void chunkDecodeIsTotalForTruncatedBody() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeVarInt(DeltaProtocol.PROTOCOL_VERSION);
        buf.writeVarLong(77L);
        buf.writeVarInt(3);
        // Checksum and data are absent: fail soft into the sentinel.
        C2SClipboardChunk decoded = C2SClipboardChunk.CODEC.decode(buf);
        assertTrue(decoded.malformed());
        assertEquals(-1, decoded.sequenceNumber(), "the sentinel drops the sequence");
        assertEquals(77L, decoded.transferId(), "correlation rides the transfer id");
        assertEquals(0, decoded.data().length);
    }

    @Test
    void statusDecodeIsTotalForUnknownOrdinals() {
        FriendlyByteBuf statusBuf = new FriendlyByteBuf(Unpooled.buffer());
        statusBuf.writeVarInt(DeltaProtocol.PROTOCOL_VERSION);
        statusBuf.writeVarLong(5L);
        statusBuf.writeVarInt(99);
        S2CClipboardStatus statusDecoded = S2CClipboardStatus.CODEC.decode(statusBuf);
        assertEquals(ClipboardUploadStatus.REJECTED, statusDecoded.status());
        assertEquals(ErrorCode.E_MALFORMED, statusDecoded.errorCode());
        assertEquals(5L, statusDecoded.transferId());

        FriendlyByteBuf errorBuf = new FriendlyByteBuf(Unpooled.buffer());
        errorBuf.writeVarInt(DeltaProtocol.PROTOCOL_VERSION);
        errorBuf.writeVarLong(5L);
        errorBuf.writeVarInt(ClipboardUploadStatus.REJECTED.ordinal());
        errorBuf.writeVarLong(0L);
        errorBuf.writeVarLong(0L);
        errorBuf.writeBoolean(true);
        errorBuf.writeVarInt(99);
        S2CClipboardStatus errorDecoded = S2CClipboardStatus.CODEC.decode(errorBuf);
        assertEquals(ErrorCode.E_MALFORMED, errorDecoded.errorCode());
        assertEquals(5L, errorDecoded.transferId());
    }

    @Test
    void worstCaseChunkStaysUnderTheWireCap() {
        // L78: measured, not assumed. Worst-case framing: 10-byte varlong
        // id, 5-byte varints (largest and smallest int), 2-byte array length
        // and a maximum configured payload chunk (4096 bytes, the config
        // ceiling) — all inside the 8192-byte C2S cap.
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        C2SClipboardChunk.CODEC.encode(buf, new C2SClipboardChunk(
                DeltaProtocol.PROTOCOL_VERSION, Long.MAX_VALUE, Integer.MAX_VALUE,
                Integer.MIN_VALUE, new byte[4096]));
        int encoded = buf.readableBytes();
        assertTrue(encoded < DeltaProtocol.MAX_C2S_PAYLOAD_BYTES,
                "worst-case chunk encoded to " + encoded + " bytes");
    }

}
