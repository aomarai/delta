package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Request chunk data for previews and history (M15, #285). The server
 * responds with {@link S2CResponseChunkData} or times out after
 * {@link #TIMEOUT_MILLIS} (origin: observed 60 s data-request timeout).
 */
public record C2SRequestChunkData(int protocolVersion, long requestId, long[] blockEntities,
        long[] chunkSections, boolean sendBlockEntitiesInChunks) implements CustomPacketPayload {

    /** Data-request timeout (origin: observed 60_000 ms). */
    public static final long TIMEOUT_MILLIS = 60_000L;

    /** Maximum sections per request (hard rule 4: cap before allocation). */
    public static final int MAX_SECTIONS = 1024;

    public static final Type<C2SRequestChunkData> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "c2s_request_chunk_data"));

    public static final StreamCodec<FriendlyByteBuf, C2SRequestChunkData> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeVarInt(msg.blockEntities().length);
                for (long key : msg.blockEntities()) {
                    buf.writeLong(key);
                }
                buf.writeVarInt(msg.chunkSections().length);
                for (long key : msg.chunkSections()) {
                    buf.writeLong(key);
                }
                buf.writeBoolean(msg.sendBlockEntitiesInChunks());
            },
            buf -> {
                int protocolVersion = buf.readVarInt();
                long requestId = buf.readVarLong();
                int beCount = Math.min(buf.readVarInt(), MAX_SECTIONS);
                long[] blockEntities = new long[beCount];
                for (int i = 0; i < beCount; i++) {
                    blockEntities[i] = buf.readLong();
                }
                int sectionCount = Math.min(buf.readVarInt(), MAX_SECTIONS);
                long[] chunkSections = new long[sectionCount];
                for (int i = 0; i < sectionCount; i++) {
                    chunkSections[i] = buf.readLong();
                }
                return new C2SRequestChunkData(protocolVersion, requestId, blockEntities, chunkSections,
                        buf.readBoolean());
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
