package com.aomarai.delta.network;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.ErrorCode;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * The server refused an operation request (§20.5, §22.6). The typed
 * {@link ErrorCode} drives client-side handling; the strings are what the
 * player sees.
 *
 * @param userMessage player-facing explanation
 * @param hint        optional actionable follow-up ("try a smaller region")
 */
public record S2COpRejected(
        int protocolVersion,
        long requestId,
        ErrorCode errorCode,
        String userMessage,
        Optional<String> hint) implements CustomPacketPayload {

    public static final Type<S2COpRejected> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaMod.MODID, "s2c_op_rejected"));

    public static final StreamCodec<FriendlyByteBuf, S2COpRejected> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                Wire.writeEnum(buf, msg.errorCode());
                buf.writeUtf(msg.userMessage());
                buf.writeBoolean(msg.hint().isPresent());
                msg.hint().ifPresent(h -> buf.writeUtf(h));
            },
            buf -> {
                int protocolVersion = buf.readVarInt();
                long requestId = buf.readVarLong();
                ErrorCode errorCode = Wire.readEnum(buf, ErrorCode.class);
                String userMessage = buf.readUtf();
                boolean hasHint = buf.readBoolean();
                Optional<String> hint = hasHint ? Optional.of(buf.readUtf()) : Optional.empty();
                return new S2COpRejected(protocolVersion, requestId, errorCode, userMessage, hint);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
