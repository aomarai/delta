package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import com.aomarai.delta.core.ErrorCode;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * The server refused an operation request (§20.5, §22.6). The typed
 * {@link ErrorCode} drives client-side handling; the strings are
 * translation KEYS (§22.7), never player-facing text — the payload has no
 * argument slots, so the client translates with its own locale. The wire
 * format is unchanged (plain strings); only their meaning is documented.
 *
 * @param userMessage translation key for the player-facing explanation
 *        ({@code delta.op_rejected.<code>})
 * @param hint        translation key for the actionable follow-up
 *        ({@code delta.op_hint.<code>}), absent when the code has no
 *        standard hint
 */
public record S2COpRejected(
        int protocolVersion,
        long requestId,
        ErrorCode errorCode,
        String userMessage,
        Optional<String> hint) implements CustomPacketPayload {

    public static final Type<S2COpRejected> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "s2c_op_rejected"));

    /** Cached for the decode path — {@code values()} clones per call (AGENTS.md L74). */
    private static final ErrorCode[] ERROR_CODES = ErrorCode.values();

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
                ErrorCode errorCode = Wire.readEnum(buf, ERROR_CODES);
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
