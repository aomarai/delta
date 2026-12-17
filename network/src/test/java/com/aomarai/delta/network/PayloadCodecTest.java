package com.aomarai.delta.network;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.Selection;
import io.netty.buffer.Unpooled;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import org.junit.jupiter.api.Test;

/**
 * Codec round-trips for every payload (§6.1) plus the hostile-input cases
 * the wire format must survive: unknown enum ordinals and oversized
 * length-prefixed byte arrays (§hard rule 4).
 */
class PayloadCodecTest {

    private static <T> T roundTrip(StreamCodec<FriendlyByteBuf, T> codec, T message) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        codec.encode(buf, message);
        return codec.decode(buf);
    }

    @Test
    void helloRoundTrips() {
        C2SHello hello = new C2SHello(1);
        assertEquals(hello, roundTrip(C2SHello.CODEC, hello));
    }

    @Test
    void helloReplyRoundTripsAccepted() {
        S2CHelloReply reply = new S2CHelloReply(1, true, Optional.empty());
        assertEquals(reply, roundTrip(S2CHelloReply.CODEC, reply));
    }

    @Test
    void helloReplyRoundTripsRejected() {
        S2CHelloReply reply = new S2CHelloReply(1, false, Optional.of(RejectReason.RATE_LIMITED));
        assertEquals(reply, roundTrip(S2CHelloReply.CODEC, reply));
    }

    @Test
    void helloReplyRejectsUnknownRejectReason() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeVarInt(1);
        buf.writeBoolean(false);
        buf.writeBoolean(true);
        buf.writeVarInt(99);
        DeltaException e = assertThrows(DeltaException.class, () -> S2CHelloReply.CODEC.decode(buf));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
    }

    @Test
    void opRequestRoundTrips() {
        Selection selection = Selection.box(0, 64, 0, 7, 70, 7);
        C2SOpRequest request = new C2SOpRequest(1, 42L, 2, 1, selection, new byte[] {1, 2, 3},
                1234L, C2SOpRequest.FLAG_DRY_RUN | C2SOpRequest.FLAG_STRICT, 343L);
        C2SOpRequest copy = roundTrip(C2SOpRequest.CODEC, request);
        assertEquals(request.protocolVersion(), copy.protocolVersion());
        assertEquals(request.requestId(), copy.requestId());
        assertEquals(request.operationTypeId(), copy.operationTypeId());
        assertEquals(request.operationSchemaVersion(), copy.operationSchemaVersion());
        assertArrayEquals(request.selection().serialize(), copy.selection().serialize());
        assertArrayEquals(request.parameters(), copy.parameters());
        assertEquals(request.seed(), copy.seed());
        assertEquals(request.flags(), copy.flags());
        assertEquals(request.declaredSizeEstimate(), copy.declaredSizeEstimate());
    }

    @Test
    void opRequestDecodeIsTotalForOversizedParameters() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeVarInt(DeltaProtocol.PROTOCOL_VERSION);
        buf.writeVarLong(7L); // requestId
        buf.writeVarInt(0); // operationTypeId
        buf.writeVarInt(0); // operationSchemaVersion
        buf.writeByteArray(Selection.box(0, 0, 0, 0, 0, 0).serialize());
        buf.writeVarInt(DeltaProtocol.MAX_C2S_PAYLOAD_BYTES + 1); // declared length
        C2SOpRequest decoded = C2SOpRequest.CODEC.decode(buf);
        assertTrue(decoded.malformed(), "oversized parameters must not crash decoding");
        assertEquals(DeltaProtocol.PROTOCOL_VERSION, decoded.protocolVersion());
        assertEquals(7L, decoded.requestId());
        assertEquals(-1, decoded.operationTypeId());
        assertEquals(-1, decoded.operationSchemaVersion());
        assertArrayEquals(new byte[0], decoded.parameters());
    }

    @Test
    void opRequestDecodeIsTotalForHostileSelection() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeVarInt(DeltaProtocol.PROTOCOL_VERSION);
        buf.writeVarLong(9L); // requestId
        buf.writeVarInt(0); // operationTypeId
        buf.writeVarInt(0); // operationSchemaVersion
        buf.writeByteArray(new byte[] {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF});
        C2SOpRequest decoded = C2SOpRequest.CODEC.decode(buf);
        assertTrue(decoded.malformed(), "invalid selection bytes must not crash decoding");
        assertEquals(9L, decoded.requestId());
    }

    @Test
    void opRequestDecodeIsTotalForTruncatedBuffer() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeVarInt(DeltaProtocol.PROTOCOL_VERSION);
        buf.writeVarLong(11L); // requestId
        C2SOpRequest decoded = C2SOpRequest.CODEC.decode(buf);
        assertTrue(decoded.malformed(), "truncated buffer must not crash decoding");
        assertEquals(11L, decoded.requestId());
    }

    @Test
    void opAcceptedRoundTrips() {
        S2COpAccepted accepted = new S2COpAccepted(1, 42L, 512L);
        assertEquals(accepted, roundTrip(S2COpAccepted.CODEC, accepted));
    }

    @Test
    void opRejectedRoundTrips() {
        // Protocol v3 (§6.1 CL-10): the typed code IS the payload — no
        // derivable strings travel on the wire.
        S2COpRejected rejected = new S2COpRejected(1, 9L, ErrorCode.E_MALFORMED);
        assertEquals(rejected, roundTrip(S2COpRejected.CODEC, rejected));
        S2COpRejected version = new S2COpRejected(2, 11L, ErrorCode.E_VERSION);
        assertEquals(version, roundTrip(S2COpRejected.CODEC, version));
    }

    @Test
    void progressRoundTrips() {
        // #170 UI4 (protocol v7, §31.14): the phase rides as the JobPhase
        // ordinal — every enum value must survive the round trip.
        for (JobPhase phase : JobPhase.values()) {
            S2CProgress progress = new S2CProgress(1, 42L, 128L, 512L, phase);
            assertEquals(progress, roundTrip(S2CProgress.CODEC, progress));
        }
    }

    @Test
    void opCompletedRoundTrips() {
        // patchHash: hex SHA-256 of the committed patch's bytes (§21.9, #107)
        String hash = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
        S2COpCompleted completed = new S2COpCompleted(1, 42L, 512L, 1234L, hash);
        assertEquals(completed, roundTrip(S2COpCompleted.CODEC, completed));
    }

    @Test
    void editEstimateRoundTrips() {
        // #152 UI4 (§31.14): the estimate request mirrors C2SOpRequest's
        // decode shape minus flags/declaredSizeEstimate — the round trip
        // must preserve every field the dialog renders.
        Selection selection = Selection.box(0, 64, 0, 7, 70, 7);
        C2SEditEstimate request = new C2SEditEstimate(1, 42L, 2, 1, selection,
                new byte[] {1, 2, 3}, 1234L);
        C2SEditEstimate copy = roundTrip(C2SEditEstimate.CODEC, request);
        assertEquals(request.protocolVersion(), copy.protocolVersion());
        assertEquals(request.requestId(), copy.requestId());
        assertEquals(request.operationTypeId(), copy.operationTypeId());
        assertEquals(request.operationSchemaVersion(), copy.operationSchemaVersion());
        assertArrayEquals(request.selection().serialize(), copy.selection().serialize());
        assertArrayEquals(request.parameters(), copy.parameters());
        assertEquals(request.seed(), copy.seed());
        assertEquals(false, copy.malformed());
    }

    @Test
    void editEstimateDecodeIsTotalForTruncatedBuffer() {
        // Hard rule 4: hostile input never crashes decoding — the
        // malformed marker travels with whatever fields decoded.
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeVarInt(DeltaProtocol.PROTOCOL_VERSION);
        buf.writeVarLong(11L); // requestId
        C2SEditEstimate decoded = C2SEditEstimate.CODEC.decode(buf);
        assertTrue(decoded.malformed(), "truncated buffer must not crash decoding");
        assertEquals(11L, decoded.requestId());
        assertEquals(-1, decoded.operationTypeId());
        assertEquals(-1, decoded.operationSchemaVersion());
        assertArrayEquals(new byte[0], decoded.parameters());
    }

    @Test
    void editEstimateRoundTripsWarnings() {
        // S2CEditEstimate carries the §22.7 warning list: empty and
        // populated, both must survive the round trip.
        S2CEditEstimate bare = new S2CEditEstimate(1, 42L, 500L, 3, 1, 0, 4096L,
                250L, java.util.List.of());
        assertEquals(bare, roundTrip(S2CEditEstimate.CODEC, bare));
        S2CEditEstimate warned = new S2CEditEstimate(1, 42L, 500L, 3, 1, 2, 4096L,
                -1L, java.util.List.of(
                        new S2CEditEstimate.EditWarning("delta.ui.op_warning.unsafe", "stone"),
                        new S2CEditEstimate.EditWarning("delta.ui.op_warning.fluids", "")));
        assertEquals(warned, roundTrip(S2CEditEstimate.CODEC, warned));
    }

    @Test
    void permissionSummaryRoundTrips() {
        // #144 (§19.3 item 2): the summary's flags are booleans — the
        // round trip must preserve both states of every gate flag.
        S2CPermissionSummary minimal = new S2CPermissionSummary(
                DeltaProtocol.PROTOCOL_VERSION, 0,
                true, false, false, false, false, false, false, false, false, false);
        assertEquals(minimal, roundTrip(S2CPermissionSummary.CODEC, minimal));
        S2CPermissionSummary full = new S2CPermissionSummary(
                DeltaProtocol.PROTOCOL_VERSION, 4,
                true, true, true, true, true, true, true, true, true, true);
        assertEquals(full, roundTrip(S2CPermissionSummary.CODEC, full));
    }
}
