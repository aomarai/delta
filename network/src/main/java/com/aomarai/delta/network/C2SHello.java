package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Client hello, sent once per join right after login (§6.1). Carries the
 * client's protocol version so the server can reject mismatches before any
 * operation traffic flows; richer capability negotiation lands with feature
 * negotiation (#46+).
 */
public record C2SHello(int protocolVersion) implements CustomPacketPayload {

    public static final Type<C2SHello> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "c2s_hello"));

    public static final StreamCodec<FriendlyByteBuf, C2SHello> CODEC = StreamCodec.of(
            (buf, msg) -> buf.writeVarInt(msg.protocolVersion()),
            buf -> new C2SHello(buf.readVarInt()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
