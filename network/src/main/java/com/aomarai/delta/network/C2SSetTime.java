package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Session packet family (M15, #285): set time, teleport, set fly speed,
 * set game mode. All gated server-side; the server re-checks before
 * applying.
 */
public record C2SSetTime(int protocolVersion, long requestId, long gameTime) implements CustomPacketPayload {

    public static final Type<C2SSetTime> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "c2s_set_time"));

    public static final StreamCodec<FriendlyByteBuf, C2SSetTime> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeVarLong(msg.gameTime());
            },
            buf -> new C2SSetTime(buf.readVarInt(), buf.readVarLong(), buf.readVarLong()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
