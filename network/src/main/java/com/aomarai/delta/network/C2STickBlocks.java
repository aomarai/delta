package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Tick blocks in a region (M15, #285): gated by the
 * {@code BUILD_DANGEROUS_TICK} permission on the server.
 */
public record C2STickBlocks(int protocolVersion, long requestId, long minX, long minY, long minZ, long maxX,
        long maxY, long maxZ) implements CustomPacketPayload {

    public static final Type<C2STickBlocks> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "c2s_tick_blocks"));

    public static final StreamCodec<FriendlyByteBuf, C2STickBlocks> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeVarLong(msg.minX());
                buf.writeVarLong(msg.minY());
                buf.writeVarLong(msg.minZ());
                buf.writeVarLong(msg.maxX());
                buf.writeVarLong(msg.maxY());
                buf.writeVarLong(msg.maxZ());
            },
            buf -> new C2STickBlocks(buf.readVarInt(), buf.readVarLong(), buf.readVarLong(), buf.readVarLong(),
                    buf.readVarLong(), buf.readVarLong(), buf.readVarLong(), buf.readVarLong()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
