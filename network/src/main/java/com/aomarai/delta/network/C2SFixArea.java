package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Repair an area (M15, #285): dangerous-build gated. The server
 * re-checks the permission before applying (hard rule 4).
 */
public record C2SFixArea(int protocolVersion, long requestId, long minX, long minY, long minZ, long maxX,
        long maxY, long maxZ) implements CustomPacketPayload {

    public static final Type<C2SFixArea> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "c2s_fix_area"));

    public static final StreamCodec<FriendlyByteBuf, C2SFixArea> CODEC = StreamCodec.of(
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
            buf -> new C2SFixArea(buf.readVarInt(), buf.readVarLong(), buf.readVarLong(), buf.readVarLong(),
                    buf.readVarLong(), buf.readVarLong(), buf.readVarLong(), buf.readVarLong()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
