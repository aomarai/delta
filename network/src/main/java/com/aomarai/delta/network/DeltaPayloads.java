package com.aomarai.delta.network;

import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * The payload table (§6.1, ADR-06): every Delta payload with its channel,
 * codec, direction and class. This is the single source of truth — the
 * server-side registration ({@code :server PayloadRegistration}) and the
 * schema snapshot test (§12) both read this table, so registration and
 * snapshot can never diverge.
 *
 * <p>Handlers are deliberately NOT part of this module: they touch
 * player-facing APIs and live with the code that owns them (§hard rule 2 —
 * {@code :server} for server logic, {@code :client} for client logic).
 * Payloads are registered {@code optional()} so vanilla clients and
 * servers are unaffected by Delta's absence.
 */
public final class DeltaPayloads {

    /**
     * One registrable payload: channel, codec, direction and class.
     *
     * @param type         channel identifier ({@code delta:<name>})
     * @param codec        wire codec, first field always the protocol version
     * @param direction    which side the payload travels toward
     * @param payloadClass the record class; the schema snapshot reflects it
     */
    public record PayloadSpec<T extends CustomPacketPayload>(
            CustomPacketPayload.Type<T> type,
            StreamCodec<? super FriendlyByteBuf, T> codec,
            PayloadDirection direction,
            Class<T> payloadClass) {}

    /**
     * All Delta payloads in registration order. Wire-relevant facts (channel
     * names, directions, record component order, enum ordinals) are pinned
     * by the schema snapshot.
     */
    public static final List<PayloadSpec<? extends CustomPacketPayload>> PAYLOADS = List.of(
            new PayloadSpec<>(C2SHello.TYPE, C2SHello.CODEC, PayloadDirection.TO_SERVER,
                    C2SHello.class),
            new PayloadSpec<>(S2CHelloReply.TYPE, S2CHelloReply.CODEC, PayloadDirection.TO_CLIENT,
                    S2CHelloReply.class),
            new PayloadSpec<>(S2CPermissionSummary.TYPE, S2CPermissionSummary.CODEC,
                    PayloadDirection.TO_CLIENT, S2CPermissionSummary.class),
            new PayloadSpec<>(C2SOpRequest.TYPE, C2SOpRequest.CODEC, PayloadDirection.TO_SERVER,
                    C2SOpRequest.class),
            new PayloadSpec<>(C2SEditEstimate.TYPE, C2SEditEstimate.CODEC,
                    PayloadDirection.TO_SERVER, C2SEditEstimate.class),
            new PayloadSpec<>(S2COpAccepted.TYPE, S2COpAccepted.CODEC, PayloadDirection.TO_CLIENT,
                    S2COpAccepted.class),
            new PayloadSpec<>(S2COpRejected.TYPE, S2COpRejected.CODEC, PayloadDirection.TO_CLIENT,
                    S2COpRejected.class),
            new PayloadSpec<>(S2CProgress.TYPE, S2CProgress.CODEC, PayloadDirection.TO_CLIENT,
                    S2CProgress.class),
            new PayloadSpec<>(S2COpCompleted.TYPE, S2COpCompleted.CODEC, PayloadDirection.TO_CLIENT,
                    S2COpCompleted.class),
            new PayloadSpec<>(S2CEditEstimate.TYPE, S2CEditEstimate.CODEC,
                    PayloadDirection.TO_CLIENT, S2CEditEstimate.class),
            new PayloadSpec<>(C2SClipboardBegin.TYPE, C2SClipboardBegin.CODEC,
                    PayloadDirection.TO_SERVER, C2SClipboardBegin.class),
            new PayloadSpec<>(C2SClipboardChunk.TYPE, C2SClipboardChunk.CODEC,
                    PayloadDirection.TO_SERVER, C2SClipboardChunk.class),
            new PayloadSpec<>(C2SClipboardEnd.TYPE, C2SClipboardEnd.CODEC,
                    PayloadDirection.TO_SERVER, C2SClipboardEnd.class),
            new PayloadSpec<>(S2CClipboardStatus.TYPE, S2CClipboardStatus.CODEC,
                    PayloadDirection.TO_CLIENT, S2CClipboardStatus.class));

    private DeltaPayloads() {}
}
