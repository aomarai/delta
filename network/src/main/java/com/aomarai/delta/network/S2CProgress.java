package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Progress update for a running operation (§20.5). Throttled server-side;
 * the client renders it as a progress bar.
 *
 * @param blocksDone  blocks applied so far
 * @param blocksTotal  blocks the operation is expected to touch
 * @param phase  the job's observable stage (§31.14, protocol v7 #170):
 *        what the job is doing when this tick reports — the wire carries
 *        the {@link JobPhase} ordinal
 */
public record S2CProgress(
        int protocolVersion,
        long requestId,
        long blocksDone,
        long blocksTotal,
        JobPhase phase) implements CustomPacketPayload {

    public static final Type<S2CProgress> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "s2c_progress"));

    public static final StreamCodec<FriendlyByteBuf, S2CProgress> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeVarLong(msg.blocksDone());
                buf.writeVarLong(msg.blocksTotal());
                // #170 (protocol v7): the §31.14 phase rides as the
                // JobPhase ordinal — ordinals are append-only (§6.1).
                buf.writeVarInt(msg.phase().ordinal());
            },
            buf -> new S2CProgress(
                    buf.readVarInt(),
                    buf.readVarLong(),
                    buf.readVarLong(),
                    buf.readVarLong(),
                    JobPhase.values()[buf.readVarInt()]));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
