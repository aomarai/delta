package com.aomarai.delta.network;

import com.aomarai.delta.DeltaMod;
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

    public static final Type<C2SOpRequest> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaMod.MODID, "c2s_op_request"));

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
            buf -> new C2SOpRequest(
                    buf.readVarInt(),
                    buf.readVarLong(),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    Selection.parse(Wire.readBoundedByteArray(buf, DeltaProtocol.MAX_C2S_PAYLOAD_BYTES)),
                    Wire.readBoundedByteArray(buf, DeltaProtocol.MAX_C2S_PAYLOAD_BYTES),
                    buf.readVarLong(),
                    buf.readVarInt(),
                    buf.readVarLong()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
