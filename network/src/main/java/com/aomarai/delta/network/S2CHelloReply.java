package com.aomarai.delta.network;

import com.aomarai.delta.DeltaMod;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Server's answer to a {@link C2SHello} (§6.1): accepted, or rejected with
 * one of the {@link RejectReason} codes. The reject reason is present
 * exactly when {@code accepted} is false.
 */
public record S2CHelloReply(
        int protocolVersion,
        boolean accepted,
        Optional<RejectReason> rejectReason) implements CustomPacketPayload {

    public static final Type<S2CHelloReply> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaMod.MODID, "s2c_hello_reply"));

    public static final StreamCodec<FriendlyByteBuf, S2CHelloReply> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeBoolean(msg.accepted());
                buf.writeBoolean(msg.rejectReason().isPresent());
                msg.rejectReason().ifPresent(reason -> Wire.writeEnum(buf, reason));
            },
            buf -> {
                int protocolVersion = buf.readVarInt();
                boolean accepted = buf.readBoolean();
                boolean hasReason = buf.readBoolean();
                Optional<RejectReason> reason =
                        hasReason ? Optional.of(Wire.readEnum(buf, RejectReason.class)) : Optional.empty();
                return new S2CHelloReply(protocolVersion, accepted, reason);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
