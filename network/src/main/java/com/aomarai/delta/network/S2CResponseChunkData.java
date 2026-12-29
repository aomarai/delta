package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Chunk/entity data response (M15, #285). {@code finished} false means
 * the request timed out or was denied; payload arrays are empty then.
 * Clientbound packets are queued and handled on the client tick, never
 * on the network thread.
 */
public record S2CResponseChunkData(int protocolVersion, long requestId, boolean finished, byte[] data)
        implements CustomPacketPayload {

    public static final Type<S2CResponseChunkData> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "s2c_response_chunk_data"));

    public static final StreamCodec<FriendlyByteBuf, S2CResponseChunkData> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeBoolean(msg.finished());
                buf.writeByteArray(msg.data());
            },
            buf -> new S2CResponseChunkData(buf.readVarInt(), buf.readVarLong(), buf.readBoolean(),
                    buf.readByteArray()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
