package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Set game mode (M15, #285): server-gated; only ops may change modes. */
public record C2SSetGameMode(int protocolVersion, long requestId, int gameMode) implements CustomPacketPayload {

    public static final Type<C2SSetGameMode> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "c2s_set_game_mode"));

    public static final StreamCodec<FriendlyByteBuf, C2SSetGameMode> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeVarInt(msg.gameMode());
            },
            buf -> new C2SSetGameMode(buf.readVarInt(), buf.readVarLong(), buf.readVarInt()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
