package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Progress update for a running operation (§20.5). Throttled server-side;
 * the client renders it as a progress bar.
 *
 * @param blocksDone  blocks applied so far
 * @param blocksTotal  blocks the operation is expected to touch
 */
public record S2CProgress(
        int protocolVersion,
        long requestId,
        long blocksDone,
        long blocksTotal) implements CustomPacketPayload {

    public static final Type<S2CProgress> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "s2c_progress"));

    public static final StreamCodec<FriendlyByteBuf, S2CProgress> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeVarLong(msg.blocksDone());
                buf.writeVarLong(msg.blocksTotal());
            },
            buf -> new S2CProgress(
                    buf.readVarInt(),
                    buf.readVarLong(),
                    buf.readVarLong(),
                    buf.readVarLong()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
