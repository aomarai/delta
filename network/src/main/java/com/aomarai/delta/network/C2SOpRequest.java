package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import com.aomarai.delta.core.Selection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * A client's request to run an editor operation (§6.1, §20.5). The server
 * validates and schedules it (#44, #45); {@code requestId} correlates the
 * request with its accept/reject, progress and completion replies.
 *
 * <p>All deserialized data is treated as hostile (§hard rule 4): the
 * selection and parameter bytes are length-capped before allocation, and
 * the selection itself is re-validated by {@link Selection#parse(byte[])}.
 *
 * <p>Decoding is total (#44): the first two fields are read strictly, and
 * any failure after that — oversized arrays, an invalid selection, a
 * truncated buffer, an unknown enum ordinal — yields
 * {@link #malformed(int, long)} instead of throwing on the network thread.
 * The malformed marker keeps {@code protocolVersion} and {@code requestId}
 * so the rejection reply can still be correlated; the rest of the buffer is
 * abandoned because packets are length-framed.
 */
public record C2SOpRequest(
        int protocolVersion,
        long requestId,
        int operationTypeId,
        int operationSchemaVersion,
        Selection selection,
        byte[] parameters,
        long seed,
        int flags,
        long declaredSizeEstimate) implements CustomPacketPayload {

    /** Bit 0: validate and cost the operation without applying anything. */
    public static final int FLAG_DRY_RUN = 1;

    /** Bit 1: render a preview only; no world state changes. */
    public static final int FLAG_PREVIEW_ONLY = 2;

    /** Bit 2: fail loudly instead of degrading gracefully. */
    public static final int FLAG_STRICT = 4;

    /**
     * Bit 3: set by the codec when decoding failed after the version and
     * request id were read (#44). Server-internal — clients never set it;
     * a client that does is rejected as malformed.
     */
    public static final int FLAG_MALFORMED = 8;

    public static final Type<C2SOpRequest> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "c2s_op_request"));

    public static final StreamCodec<FriendlyByteBuf, C2SOpRequest> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeVarInt(msg.operationTypeId());
                buf.writeVarInt(msg.operationSchemaVersion());
                buf.writeByteArray(msg.selection().serialize());
                buf.writeByteArray(msg.parameters());
                buf.writeVarLong(msg.seed());
                buf.writeVarInt(msg.flags());
                buf.writeVarLong(msg.declaredSizeEstimate());
            },
            buf -> {
                int protocolVersion = buf.readVarInt();
                long requestId = buf.readVarLong();
                try {
                    return new C2SOpRequest(
                            protocolVersion,
                            requestId,
                            buf.readVarInt(),
                            buf.readVarInt(),
                            Selection.parse(Wire.readBoundedByteArray(buf, DeltaProtocol.MAX_C2S_PAYLOAD_BYTES)),
                            Wire.readBoundedByteArray(buf, DeltaProtocol.MAX_C2S_PAYLOAD_BYTES),
                            buf.readVarLong(),
                            buf.readVarInt(),
                            buf.readVarLong());
                } catch (RuntimeException e) {
                    // DeltaException (E_TOO_LARGE from the length caps,
                    // E_MALFORMED from enum/selection validation), an
                    // index-out-of-bounds on a truncated buffer, or anything
                    // else the hostile bytes produce: fail soft into the
                    // malformed sentinel. Never propagate to the network
                    // thread — that would kill the connection on hostile
                    // input (§hard rule 4).
                    return malformed(protocolVersion, requestId);
                }
            });

    /**
     * Sentinel for a request whose body failed to decode (#44): the trusted
     * header fields are preserved, the rest is zeroed with a -1 type id and
     * the {@link #FLAG_MALFORMED} marker. The admission layer turns this
     * into a typed {@code E_MALFORMED} rejection.
     */
    public static C2SOpRequest malformed(int protocolVersion, long requestId) {
        return new C2SOpRequest(
                protocolVersion,
                requestId,
                -1,
                -1,
                Selection.box(0, 0, 0, 0, 0, 0),
                new byte[0],
                0L,
                FLAG_MALFORMED,
                0L);
    }

    /** True when the codec could not decode the request body (#44). */
    public boolean malformed() {
        return (flags & FLAG_MALFORMED) != 0;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
