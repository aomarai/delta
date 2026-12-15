package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Ends a chunked clipboard upload (§20.5, §20.6 step 4, #136): signals that
 * the client has streamed every chunk. The server then verifies the whole
 * artifact — received length, whole-artifact CRC-32, envelope decode,
 * descriptor resolution, caps — and replies once with accept (stored) or a
 * typed rejection.
 *
 * <p>The header is the whole payload, so decoding is total by construction:
 * no body can fail, and the malformed-sentinel pattern of
 * {@link C2SClipboardBegin} does not apply.
 */
public record C2SClipboardEnd(
        int protocolVersion,
        long transferId) implements CustomPacketPayload {

    public static final Type<C2SClipboardEnd> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "c2s_clipboard_end"));

    public static final StreamCodec<FriendlyByteBuf, C2SClipboardEnd> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.transferId());
            },
            buf -> new C2SClipboardEnd(buf.readVarInt(), buf.readVarLong()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
