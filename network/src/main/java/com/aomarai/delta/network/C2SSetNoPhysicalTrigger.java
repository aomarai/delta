package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Set the no-physical-trigger flag for the sender (M15, #285): the
 * PHANTOM capability. Enforced server-side — a client claim alone
 * never grants it.
 */
public record C2SSetNoPhysicalTrigger(int protocolVersion, long requestId, boolean enabled)
        implements CustomPacketPayload {

    public static final Type<C2SSetNoPhysicalTrigger> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "c2s_set_no_physical_trigger"));

    public static final StreamCodec<FriendlyByteBuf, C2SSetNoPhysicalTrigger> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeBoolean(msg.enabled());
            },
            buf -> new C2SSetNoPhysicalTrigger(buf.readVarInt(), buf.readVarLong(), buf.readBoolean()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
