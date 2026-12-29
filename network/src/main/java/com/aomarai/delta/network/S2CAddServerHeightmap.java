package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Server heightmap push (M15, #285): the server's heightmap for a
 * region, used by previews. Clientbound.
 */
public record S2CAddServerHeightmap(int protocolVersion, long requestId, long minX, long minZ, long maxX, long maxZ,
        int[] heights) implements CustomPacketPayload {

    public static final Type<S2CAddServerHeightmap> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "s2c_add_server_heightmap"));

    public static final StreamCodec<FriendlyByteBuf, S2CAddServerHeightmap> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeVarLong(msg.minX());
                buf.writeVarLong(msg.minZ());
                buf.writeVarLong(msg.maxX());
                buf.writeVarLong(msg.maxZ());
                buf.writeVarInt(msg.heights().length);
                for (int h : msg.heights()) {
                    buf.writeVarInt(h);
                }
            },
            buf -> {
                int protocolVersion = buf.readVarInt();
                long requestId = buf.readVarLong();
                long minX = buf.readVarLong();
                long minZ = buf.readVarLong();
                long maxX = buf.readVarLong();
                long maxZ = buf.readVarLong();
                int[] heights = new int[buf.readVarInt()];
                for (int i = 0; i < heights.length; i++) {
                    heights[i] = buf.readVarInt();
                }
                return new S2CAddServerHeightmap(protocolVersion, requestId, minX, minZ, maxX, maxZ, heights);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
