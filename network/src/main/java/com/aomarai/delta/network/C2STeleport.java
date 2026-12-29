package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Teleport the sender (M15, #285): server-gated. */
public record C2STeleport(int protocolVersion, long requestId, double x, double y, double z, float yaw, float pitch)
        implements CustomPacketPayload {

    public static final Type<C2STeleport> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "c2s_teleport"));

    public static final StreamCodec<FriendlyByteBuf, C2STeleport> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeDouble(msg.x());
                buf.writeDouble(msg.y());
                buf.writeDouble(msg.z());
                buf.writeFloat(msg.yaw());
                buf.writeFloat(msg.pitch());
            },
            buf -> new C2STeleport(buf.readVarInt(), buf.readVarLong(), buf.readDouble(), buf.readDouble(),
                    buf.readDouble(), buf.readFloat(), buf.readFloat()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
