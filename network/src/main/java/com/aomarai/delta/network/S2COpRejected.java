package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import com.aomarai.delta.core.ErrorCode;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * The server refused an operation request (§20.5, §22.6). The typed
 * {@link ErrorCode} IS the whole payload (§6.1 CL-10, protocol v3): the
 * player-facing translation keys ({@code delta.op_rejected.<code>} /
 * {@code delta.op_hint.<code>}) are fully derivable from the code and
 * resolved client-side in the client's locale (§22.7) — no strings
 * travel on the wire, so the key layout cannot drift. The command channel
 * renders the derived keys server-side ({@code EditCommands}); the network
 * channel's player-facing display is editor-UX surface (§22.4 screens and
 * HUD, §31.14 notifications, §22.6's hint column) and arrives with the
 * client editor work — M5 ships preview and agreement only. Until then
 * {@code S2COpsLogger} keeps dev runs observable.
 */
public record S2COpRejected(
        int protocolVersion,
        long requestId,
        ErrorCode errorCode) implements CustomPacketPayload {

    public static final Type<S2COpRejected> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "s2c_op_rejected"));

    /** Cached for the decode path — {@code values()} clones per call (AGENTS.md L74). */
    private static final ErrorCode[] ERROR_CODES = ErrorCode.values();

    public static final StreamCodec<FriendlyByteBuf, S2COpRejected> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                Wire.writeEnum(buf, msg.errorCode());
            },
            buf -> new S2COpRejected(
                    buf.readVarInt(),
                    buf.readVarLong(),
                    Wire.readEnum(buf, ERROR_CODES)));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
