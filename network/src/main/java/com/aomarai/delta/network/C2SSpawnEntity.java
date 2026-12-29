package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Spawn an entity from editor data (M15, #285): used by the paste
 * engine and display-entity screens. The server validates the entity
 * type and bounds before spawning (hard rule 4).
 */
public record C2SSpawnEntity(int protocolVersion, long requestId, String entityType, double x, double y, double z,
        byte[] nbt) implements CustomPacketPayload {

    public static final Type<C2SSpawnEntity> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "c2s_spawn_entity"));

    public static final StreamCodec<FriendlyByteBuf, C2SSpawnEntity> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeUtf(msg.entityType());
                buf.writeDouble(msg.x());
                buf.writeDouble(msg.y());
                buf.writeDouble(msg.z());
                buf.writeByteArray(msg.nbt());
            },
            buf -> new C2SSpawnEntity(buf.readVarInt(), buf.readVarLong(), buf.readUtf(), buf.readDouble(),
                    buf.readDouble(), buf.readDouble(), buf.readByteArray()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
