package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * The server accepted an operation request (§20.5) and will run it;
 * progress and completion follow on the same {@code requestId}.
 *
 * @param estimatedCostBlocks server-side cost estimate in blocks; the
 *        client's declared estimate is never trusted verbatim (§hard rule 4)
 */
public record S2COpAccepted(
        int protocolVersion,
        long requestId,
        long estimatedCostBlocks) implements CustomPacketPayload {

    public static final Type<S2COpAccepted> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "s2c_op_accepted"));

    public static final StreamCodec<FriendlyByteBuf, S2COpAccepted> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeVarLong(msg.estimatedCostBlocks());
            },
            buf -> new S2COpAccepted(
                    buf.readVarInt(),
                    buf.readVarLong(),
                    buf.readVarLong()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
