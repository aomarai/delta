package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * The server's estimate for an edit the client has not committed yet
 * (#152 UI4, §31.14 confirm-dialog stats): every number is the SERVER's
 * plan result, never the client's guess (§22.1, §hard rule 4). The
 * confirm dialog renders these fields plus the plan-time policy warnings
 * (data — keys plus arguments, translated client-side §22.7).
 *
 * <p>{@link #etaMillis} is {@code -1} when no measured throughput exists
 * yet (a fresh server has no edit-time samples — the dialog shows
 * "measuring" instead of a guess, AGENTS "measure, do not guess").
 * {@link #blockEntities} counts the block entities inside the selection
 * in LOADED chunk columns only; the unloaded remainder is covered by
 * {@link #chunksToLoad} (the job loads and generates them as it applies,
 * §21.13). {@link #undoSpaceBytes} is the estimated history cost of the
 * edit: the sum of the encoded section bodies plus the per-section
 * fingerprint slots (§8.2 accounting) — an estimate, the way §32.12's
 * example ("~14 MB") is one.
 *
 * <p>Sent server-to-client only; the client-side handler enqueues the
 * {@link DeltaFeedback.EditEstimate} projection the editor UI drains on
 * its main thread.
 */
public record S2CEditEstimate(
        int protocolVersion,
        long requestId,
        long estimatedBlocks,
        int sectionCount,
        int chunksToLoad,
        int blockEntities,
        long undoSpaceBytes,
        long etaMillis,
        List<EditWarning> warnings) implements CustomPacketPayload {

    /**
     * One plan-time visible warning (#126, §22.7): a translation key plus
     * its data argument (an id list — data, not player text; the client
     * translates with its own locale). Mirrors the server's
     * {@code OpPipeline.OpWarning} shape.
     */
    public record EditWarning(String messageKey, String argument) {}

    /** ETA sentinel: no measured throughput to project from yet. */
    public static final long ETA_UNKNOWN = -1L;

    public static final Type<S2CEditEstimate> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "s2c_edit_estimate"));

    public static final StreamCodec<FriendlyByteBuf, S2CEditEstimate> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeVarLong(msg.estimatedBlocks());
                buf.writeVarInt(msg.sectionCount());
                buf.writeVarInt(msg.chunksToLoad());
                buf.writeVarInt(msg.blockEntities());
                buf.writeVarLong(msg.undoSpaceBytes());
                buf.writeVarLong(msg.etaMillis());
                buf.writeVarInt(msg.warnings().size());
                for (EditWarning warning : msg.warnings()) {
                    buf.writeUtf(warning.messageKey());
                    buf.writeUtf(warning.argument());
                }
            },
            buf -> new S2CEditEstimate(
                    buf.readVarInt(),
                    buf.readVarLong(),
                    buf.readVarLong(),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readVarLong(),
                    buf.readVarLong(),
                    readWarnings(buf)));

    /** Warnings decode last, matching the encode order above (server-trusted direction). */
    private static List<EditWarning> readWarnings(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        List<EditWarning> warnings = new ArrayList<>(Math.max(0, count));
        for (int i = 0; i < count; i++) {
            warnings.add(new EditWarning(buf.readUtf(), buf.readUtf()));
        }
        return List.copyOf(warnings);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
