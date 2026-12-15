package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Starts a chunked clipboard upload (§20.5 :1747-1758, §20.6 step 1, #136):
 * the transfer id, the declared total artifact length, the declared format
 * tag and the CRC-32 checksum of the whole artifact. The server checks the
 * permission, the per-player upload slot and the declared length against
 * the limit before allocating anything (step 2).
 *
 * <p>Decoding is total (#44 pattern): {@code protocolVersion} and
 * {@code transferId} are read strictly — they are the correlation keys every
 * reply needs — and any failure after that yields {@link #malformed(int, long)}
 * instead of throwing on the network thread. The malformed marker keeps the
 * trusted header; {@code declaredBytes == -1} is the sentinel the handler
 * turns into a typed {@code E_MALFORMED} rejection (a legitimate declaration
 * is always ≥ 1).
 */
public record C2SClipboardBegin(
        int protocolVersion,
        long transferId,
        long declaredBytes,
        int formatTag,
        long artifactChecksum) implements CustomPacketPayload {

    public static final Type<C2SClipboardBegin> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "c2s_clipboard_begin"));

    public static final StreamCodec<FriendlyByteBuf, C2SClipboardBegin> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.transferId());
                buf.writeVarLong(msg.declaredBytes());
                buf.writeVarInt(msg.formatTag());
                buf.writeVarLong(msg.artifactChecksum());
            },
            buf -> {
                int protocolVersion = buf.readVarInt();
                long transferId = buf.readVarLong();
                try {
                    return new C2SClipboardBegin(
                            protocolVersion,
                            transferId,
                            buf.readVarLong(),
                            buf.readVarInt(),
                            buf.readVarLong());
                } catch (RuntimeException e) {
                    // Hostile or truncated bytes: fail soft into the
                    // malformed sentinel — never propagate to the network
                    // thread (§hard rule 4).
                    return malformed(protocolVersion, transferId);
                }
            });

    /** Sentinel for a begin whose body failed to decode (#44 pattern). */
    public static C2SClipboardBegin malformed(int protocolVersion, long transferId) {
        return new C2SClipboardBegin(protocolVersion, transferId, -1L, -1, 0L);
    }

    /** True when the codec could not decode the begin body. */
    public boolean malformed() {
        return declaredBytes < 0L;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
