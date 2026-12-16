package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import com.aomarai.delta.core.Selection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * A client's request to estimate an operation before committing it
 * (#152 UI4, §31.14 "dry run reports before committing"): the confirm
 * dialog's stats (sections, chunks to load, block entities, ETA, undo
 * space, policy warnings) come from the SERVER's plan, never from the
 * client's guess (§22.1). The shape mirrors {@link C2SOpRequest} minus
 * the flags and the declared-size estimate — an estimate submits no job,
 * holds no job slot and writes nothing.
 *
 * <p>Deserialization is total like {@link C2SOpRequest}'s: the protocol
 * version and request id are read strictly first, and any failure after
 * that — an oversized selection, invalid parameters, a truncated buffer —
 * yields the {@link #malformed} sentinel instead of throwing on the
 * network thread (§hard rule 4). The sentinel's {@code operationTypeId}
 * is {@link #MALFORMED_TYPE_ID}; the handler turns it into a typed
 * {@code E_MALFORMED} rejection correlated by the kept request id.
 */
public record C2SEditEstimate(
        int protocolVersion,
        long requestId,
        int operationTypeId,
        int operationSchemaVersion,
        Selection selection,
        byte[] parameters,
        long seed) implements CustomPacketPayload {

    /** The sentinel type id marking a request whose body failed to decode. */
    public static final int MALFORMED_TYPE_ID = -1;

    public static final Type<C2SEditEstimate> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "c2s_edit_estimate"));

    public static final StreamCodec<FriendlyByteBuf, C2SEditEstimate> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeVarInt(msg.operationTypeId());
                buf.writeVarInt(msg.operationSchemaVersion());
                buf.writeByteArray(msg.selection().serialize());
                buf.writeByteArray(msg.parameters());
                buf.writeVarLong(msg.seed());
            },
            buf -> {
                int protocolVersion = buf.readVarInt();
                long requestId = buf.readVarLong();
                try {
                    return new C2SEditEstimate(
                            protocolVersion,
                            requestId,
                            buf.readVarInt(),
                            buf.readVarInt(),
                            Selection.parse(
                                    Wire.readBoundedByteArray(buf, DeltaProtocol.MAX_C2S_PAYLOAD_BYTES)),
                            Wire.readBoundedByteArray(buf, DeltaProtocol.MAX_C2S_PAYLOAD_BYTES),
                            buf.readVarLong());
                } catch (RuntimeException e) {
                    // Same fail-soft contract as C2SOpRequest's decode:
                    // never propagate to the network thread (§hard rule 4).
                    return malformed(protocolVersion, requestId);
                }
            });

    /**
     * The sentinel for a request whose body failed to decode: the trusted
     * header fields are preserved, the rest is zeroed with the malformed
     * type id.
     */
    public static C2SEditEstimate malformed(int protocolVersion, long requestId) {
        return new C2SEditEstimate(
                protocolVersion,
                requestId,
                MALFORMED_TYPE_ID,
                -1,
                Selection.box(0, 0, 0, 0, 0, 0),
                new byte[0],
                0L);
    }

    /** True when the codec could not decode the request body. */
    public boolean malformed() {
        return operationTypeId == MALFORMED_TYPE_ID;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
