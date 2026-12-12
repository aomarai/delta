package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Final message for an operation (§20.5): the request is done, whether it
 * succeeded or was cancelled — rejections arrive as {@link S2COpRejected}
 * instead, so completion implies the operation ran.
 *
 * @param blocksChanged blocks actually changed (undo journal size input)
 * @param elapsedMillis server-side wall time of the operation
 * @param patchHash hex SHA-256 of the committed patch's serialized bytes
 *        (§21.9). The §6.1 dev-build agreement check compares it with
 *        the client's preview hash and logs mismatches (#109).
 */
public record S2COpCompleted(
        int protocolVersion,
        long requestId,
        long blocksChanged,
        long elapsedMillis,
        String patchHash) implements CustomPacketPayload {

    public static final Type<S2COpCompleted> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "s2c_op_completed"));

    public static final StreamCodec<FriendlyByteBuf, S2COpCompleted> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeVarLong(msg.blocksChanged());
                buf.writeVarLong(msg.elapsedMillis());
                buf.writeUtf(msg.patchHash());
            },
            buf -> new S2COpCompleted(
                    buf.readVarInt(),
                    buf.readVarLong(),
                    buf.readVarLong(),
                    buf.readVarLong(),
                    buf.readUtf()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
