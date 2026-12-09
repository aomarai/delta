package com.aomarai.delta.network;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
    void opRequestRejectsOversizedParameters() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeVarInt(1); // protocolVersion
        buf.writeVarLong(7L); // requestId
        buf.writeVarInt(0); // operationTypeId
        buf.writeVarInt(0); // operationSchemaVersion
        buf.writeByteArray(Selection.box(0, 0, 0, 0, 0, 0).serialize());
        buf.writeVarInt(DeltaProtocol.MAX_C2S_PAYLOAD_BYTES + 1); // parameters length
        DeltaException e = assertThrows(DeltaException.class, () -> C2SOpRequest.CODEC.decode(buf));
        assertEquals(ErrorCode.E_TOO_LARGE, e.code());
    }

    @Test
    void opAcceptedRoundTrips() {
        S2COpAccepted accepted = new S2COpAccepted(1, 42L, 512L);
        assertEquals(accepted, roundTrip(S2COpAccepted.CODEC, accepted));
    }

    @Test
    void opRejectedRoundTripsWithHint() {
        S2COpRejected rejected = new S2COpRejected(1, 9L, ErrorCode.E_MALFORMED, "bad request",
                Optional.of("shrink the selection"));
        assertEquals(rejected, roundTrip(S2COpRejected.CODEC, rejected));
    }

    @Test
    void opRejectedRoundTripsWithoutHint() {
        S2COpRejected rejected = new S2COpRejected(1, 9L, ErrorCode.E_VERSION, "version",
                Optional.empty());
        assertEquals(rejected, roundTrip(S2COpRejected.CODEC, rejected));
    }

    @Test
    void progressRoundTrips() {
        S2CProgress progress = new S2CProgress(1, 42L, 128L, 512L);
        assertEquals(progress, roundTrip(S2CProgress.CODEC, progress));
    }

    @Test
    void opCompletedRoundTrips() {
        S2COpCompleted completed = new S2COpCompleted(1, 42L, 512L, 1234L);
        assertEquals(completed, roundTrip(S2COpCompleted.CODEC, completed));
    }
}
