package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Set fly speed (M15, #285): server-gated, capped by the server. */
public record C2SSetFlySpeed(int protocolVersion, long requestId, double speed) implements CustomPacketPayload {

    public static final Type<C2SSetFlySpeed> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "c2s_set_fly_speed"));

    public static final StreamCodec<FriendlyByteBuf, C2SSetFlySpeed> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeDouble(msg.speed());
            },
            buf -> new C2SSetFlySpeed(buf.readVarInt(), buf.readVarLong(), buf.readDouble()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
