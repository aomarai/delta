package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Final message for an operation (§20.5): the request is done, whether it
 * succeeded or was cancelled — rejections arrive as {@link S2COpRejected}
 * instead, so completion implies the operation ran.
 *
 * @param blocksChanged blocks actually changed (undo journal size input)
 * @param elapsedMillis server-side wall time of the operation
 */
public record S2COpCompleted(
        int protocolVersion,
        long requestId,
        long blocksChanged,
        long elapsedMillis) implements CustomPacketPayload {

    public static final Type<S2COpCompleted> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "s2c_op_completed"));

    public static final StreamCodec<FriendlyByteBuf, S2COpCompleted> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeVarLong(msg.blocksChanged());
                buf.writeVarLong(msg.elapsedMillis());
            },
            buf -> new S2COpCompleted(
                    buf.readVarInt(),
                    buf.readVarLong(),
                    buf.readVarLong(),
                    buf.readVarLong()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
