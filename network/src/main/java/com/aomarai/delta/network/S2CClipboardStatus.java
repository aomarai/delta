package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import com.aomarai.delta.core.ErrorCode;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Server status of a chunked clipboard upload (§20.5 :1747-1758, §20.6,
 * #136): accepted (transfer slot allocated), progress (bytes received so
 * far), or rejected/aborted with the typed {@link ErrorCode}.
 *
 * <p>{@code errorCode} is present for {@link ClipboardUploadStatus#REJECTED}
 * only and absent otherwise — encoded as a presence flag plus the ordinal,
 * the {@link S2CHelloReply} reject-reason pattern. {@code costBlocks} carries
 * the §20.6 step-4 estimate of affected cells on ACCEPTED (0 otherwise).
 *
 * <p>Decoding is total (#44 pattern): {@code protocolVersion} and
 * {@code transferId} are read strictly — they correlate the reply — and any
 * failure after that yields {@link #malformed(int, long)} instead of throwing
 * on the network thread (§hard rule 4).
 */
public record S2CClipboardStatus(
        int protocolVersion,
        long transferId,
        ClipboardUploadStatus status,
        long receivedBytes,
        long costBlocks,
        ErrorCode errorCode) implements CustomPacketPayload {

    public static final Type<S2CClipboardStatus> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "s2c_clipboard_status"));

    /** Caller-cached constants arrays — {@code values()} clones per call (L74). */
    private static final ClipboardUploadStatus[] STATUSES = ClipboardUploadStatus.values();
    private static final ErrorCode[] ERROR_CODES = ErrorCode.values();

    public static final StreamCodec<FriendlyByteBuf, S2CClipboardStatus> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.transferId());
                Wire.writeEnum(buf, msg.status());
                buf.writeVarLong(msg.receivedBytes());
                buf.writeVarLong(msg.costBlocks());
                boolean hasError = msg.errorCode() != null;
                buf.writeBoolean(hasError);
                if (hasError) {
                    Wire.writeEnum(buf, msg.errorCode());
                }
            },
            buf -> {
                int protocolVersion = buf.readVarInt();
                long transferId = buf.readVarLong();
                try {
                    ClipboardUploadStatus status = Wire.readEnum(buf, STATUSES);
                    long receivedBytes = buf.readVarLong();
                    long costBlocks = buf.readVarLong();
                    ErrorCode errorCode = null;
                    if (buf.readBoolean()) {
                        errorCode = Wire.readEnum(buf, ERROR_CODES);
                    }
                    return new S2CClipboardStatus(protocolVersion, transferId, status,
                            receivedBytes, costBlocks, errorCode);
                } catch (RuntimeException e) {
                    // Hostile or truncated bytes (§hard rule 4): fail soft
                    // into the malformed sentinel, keeping the trusted header.
                    return malformed(protocolVersion, transferId);
                }
            });

    /** Sentinel for a status whose body failed to decode (#44 pattern). */
    public static S2CClipboardStatus malformed(int protocolVersion, long transferId) {
        return new S2CClipboardStatus(protocolVersion, transferId, ClipboardUploadStatus.REJECTED,
                0L, 0L, ErrorCode.E_MALFORMED);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
