package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * One chunk of a chunked clipboard upload (§20.5, §20.6 step 3, #136): a
 * sequence number, a CRC-32 checksum of the chunk payload, and the payload
 * itself. The client streams chunks with CONSECUTIVE sequence numbers; the
 * server buffers them in a bounded structure and aborts on any
 * out-of-order or duplicate chunk.
 *
 * <p>The payload is length-capped at the wire cap before allocation
 * ({@link Wire#readBoundedByteArray}, §hard rule 4); the operational chunk
 * size is smaller and config-driven (server-side check — a chunk above it
 * aborts the transfer with a typed rejection).
 *
 * <p>Decoding is total (#44 pattern): {@code protocolVersion} and
 * {@code transferId} are read strictly — they correlate the reply — and any
 * failure after that yields {@link #malformed(int, long)}. The marker keeps
 * the trusted header; {@code sequenceNumber == -1} is the sentinel the
 * handler turns into a typed {@code E_MALFORMED} rejection (a legitimate
 * sequence number is always ≥ 0). A partially-read sequence number is
 * dropped: correlation rides the transfer id alone, and the handler
 * rejects a malformed chunk without touching the transfer.
 */
public record C2SClipboardChunk(
        int protocolVersion,
        long transferId,
        int sequenceNumber,
        int checksum,
        byte[] data) implements CustomPacketPayload {

    public static final Type<C2SClipboardChunk> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "c2s_clipboard_chunk"));

    public static final StreamCodec<FriendlyByteBuf, C2SClipboardChunk> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.transferId());
                buf.writeVarInt(msg.sequenceNumber());
                buf.writeVarInt(msg.checksum());
                buf.writeByteArray(msg.data());
            },
            buf -> {
                int protocolVersion = buf.readVarInt();
                long transferId = buf.readVarLong();
                try {
                    return new C2SClipboardChunk(
                            protocolVersion,
                            transferId,
                            buf.readVarInt(),
                            buf.readVarInt(),
                            Wire.readBoundedByteArray(buf, DeltaProtocol.MAX_C2S_PAYLOAD_BYTES));
                } catch (RuntimeException e) {
                    // Hostile or truncated bytes: fail soft into the
                    // malformed sentinel (§hard rule 4). Correlation rides
                    // the transfer id; the sequence number is dropped.
                    return malformed(protocolVersion, transferId);
                }
            });

    /** Sentinel for a chunk whose body failed to decode (#44 pattern). */
    public static C2SClipboardChunk malformed(int protocolVersion, long transferId) {
        return new C2SClipboardChunk(protocolVersion, transferId, -1, 0, new byte[0]);
    }

    /** True when the codec could not decode the chunk body. */
    public boolean malformed() {
        return sequenceNumber < 0;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
