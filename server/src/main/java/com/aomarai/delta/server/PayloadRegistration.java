package com.aomarai.delta.server;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.network.C2SFixArea;
import com.aomarai.delta.network.C2SRequestChunkData;
import com.aomarai.delta.network.C2SSetFlySpeed;
import com.aomarai.delta.network.C2SSetGameMode;
import com.aomarai.delta.network.C2SSetNoPhysicalTrigger;
import com.aomarai.delta.network.C2SSetTime;
import com.aomarai.delta.network.C2SSpawnEntity;
import com.aomarai.delta.network.C2STeleport;
import com.aomarai.delta.network.C2STickBlocks;
import com.aomarai.delta.network.C2SHello;
import com.aomarai.delta.network.C2SClipboardBegin;
import com.aomarai.delta.network.C2SClipboardChunk;
import com.aomarai.delta.network.C2SClipboardEnd;
import com.aomarai.delta.network.C2SEditEstimate;
import com.aomarai.delta.network.C2SOpRequest;
import com.aomarai.delta.network.DeltaPayloads;
import com.aomarai.delta.network.DeltaPayloads.PayloadSpec;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.network.HelloReplyHandler;
import com.aomarai.delta.network.OpFeedbackHandler;
import com.aomarai.delta.network.PayloadDirection;
import com.aomarai.delta.network.S2CHelloReply;
import com.aomarai.delta.network.S2COpAccepted;
import com.aomarai.delta.network.S2COpCompleted;
import com.aomarai.delta.network.S2COpRejected;
import com.aomarai.delta.network.S2COpsLogger;
import com.aomarai.delta.network.PermissionSummaryHandler;
import com.aomarai.delta.network.S2CPermissionSummary;
import com.aomarai.delta.network.S2CClipboardStatus;
import com.aomarai.delta.network.S2CEditEstimate;
import com.aomarai.delta.network.S2CProgress;
import com.aomarai.delta.network.S2CAddServerHeightmap;
import com.aomarai.delta.network.S2CCustomBlockSync;
import com.aomarai.delta.network.S2CEditorWarning;
import com.aomarai.delta.network.S2CResponseChunkData;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;
import net.neoforged.neoforge.network.registration.HandlerThread;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Payload registration (§6.1, ADR-06, #44): pairs the shared payload table
 * in {@code :network} with the handlers that own them. Every payload is
 * registered {@code optional()} — vanilla clients and servers are unaffected
 * by Delta's absence — and {@code executesOn(MAIN)} because handlers touch
 * player-facing APIs.
 *
 * <p>FML routes {@code @SubscribeEvent} methods by event type:
 * {@link RegisterPayloadHandlersEvent} is an {@code IModBusEvent}, so the
 * handler lands on the mod bus automatically (FML 10 has no explicit bus
 * attribute). The event fires on every dist — the dedicated server and the
 * integrated server alike — and the handlers it registers are the ones
 * #43 proved: server-bound payloads reach {@link HelloHandler} and
 * {@link OpRequestHandler} (server-only logic, §hard rule 2), client-bound
 * payloads reach the side-safe {@link HelloReplyHandler} /
 * {@link OpFeedbackHandler} / {@link S2COpsLogger}.
 *
 * <p>Handlers are keyed by payload CLASS, not by table position: the table
 * in {@code :network} stays the single source of truth for wire facts, and
 * this dispatch fails fast ({@link IllegalStateException}) when a payload
 * has no handler instead of silently dropping it.
 */
@EventBusSubscriber(modid = DeltaMod.MODID)
public final class PayloadRegistration {

    @SubscribeEvent
    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(DeltaMod.MODID)
                .versioned(DeltaProtocol.PROTOCOL_VERSION_STRING)
                .optional()
                .executesOn(HandlerThread.MAIN);
        for (PayloadSpec<? extends CustomPacketPayload> spec : DeltaPayloads.PAYLOADS) {
            registerOne(registrar, spec);
        }
        DeltaMod.LOGGER.info("Delta registered {} network payloads (protocol version {})",
                DeltaPayloads.PAYLOADS.size(), DeltaProtocol.PROTOCOL_VERSION);
    }

    /**
     * Raw-typed dispatch: the spec table is heterogeneous, so the generic
     * parameters are cast to raw once, here. The cast is safe by
     * construction — each spec's type, codec and handler class are built
     * from the same payload class ({@link #handlerFor} keys on it).
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void registerOne(PayloadRegistrar registrar,
            PayloadSpec<? extends CustomPacketPayload> spec) {
        IPayloadHandler<?> handler = handlerFor(spec.payloadClass());
        if (spec.direction() == PayloadDirection.TO_SERVER) {
            registrar.playToServer((CustomPacketPayload.Type) spec.type(),
                    (StreamCodec) spec.codec(), (IPayloadHandler) handler);
        } else {
            registrar.playToClient((CustomPacketPayload.Type) spec.type(),
                    (StreamCodec) spec.codec(), (IPayloadHandler) handler);
        }
    }

    /**
     * The handler that owns a payload class. Server-bound payloads get the
     * server logic; client-bound payloads get the side-safe loggers. An
     * unlisted class is a wiring bug — fail fast at startup, never drop a
     * payload silently (§hard rule 8: no swallow).
     */
    private static IPayloadHandler<CustomPacketPayload> handlerFor(
            Class<? extends CustomPacketPayload> payloadClass) {
        // Explicit lambdas with checked downcasts: the dispatch table pairs
        // each payload class with its handler by construction, so a wrong
        // pairing would ClassCastException here at startup — never silently
        // drop a payload (§hard rule 8).
        if (payloadClass == C2SHello.class) {
            return (payload, context) -> HelloHandler.handle((C2SHello) payload, context);
        }
        if (payloadClass == C2SOpRequest.class) {
            return (payload, context) -> OpRequestHandler.handle((C2SOpRequest) payload, context);
        }
        if (payloadClass == C2SEditEstimate.class) {
            return (payload, context) ->
                    EditEstimateHandler.handle((C2SEditEstimate) payload, context);
        }
        if (payloadClass == C2SClipboardBegin.class) {
            return (payload, context) ->
                    ClipboardUploadHandler.handle((C2SClipboardBegin) payload, context);
        }
        if (payloadClass == C2SClipboardChunk.class) {
            return (payload, context) ->
                    ClipboardUploadHandler.handle((C2SClipboardChunk) payload, context);
        }
        if (payloadClass == C2SClipboardEnd.class) {
            return (payload, context) -> ClipboardUploadHandler.handle((C2SClipboardEnd) payload, context);
        }
        if (payloadClass == S2CHelloReply.class) {
            return (payload, context) -> HelloReplyHandler.handle((S2CHelloReply) payload, context);
        }
        if (payloadClass == S2CPermissionSummary.class) {
            return (payload, context) ->
                    PermissionSummaryHandler.handle((S2CPermissionSummary) payload, context);
        }
        // Op-lifecycle payloads carry the structured UI feedback bridge
        // (#151, §32.12): the same debug line as the logger, plus a
        // DeltaFeedbackQueue offer the client drains. The clipboard status
        // stays dev-only logging — its UI consumer is the upload path
        // (UI4), not the P0 tool surface. The edit estimate (#152 UI4)
        // joins the group: the confirm dialog's stats ride the same queue.
        if (payloadClass == S2COpAccepted.class
                || payloadClass == S2COpRejected.class
                || payloadClass == S2CProgress.class
                || payloadClass == S2COpCompleted.class
                || payloadClass == S2CEditEstimate.class) {
            return OpFeedbackHandler::handle;
        }
        if (payloadClass == S2CClipboardStatus.class) {
            return S2COpsLogger::log;
        }
        // Packet completion (#285): serverbound handlers gate through
        // PacketPermissionGate; clientbound payloads are debug-logged.
        if (payloadClass == C2SRequestChunkData.class) {
            return (payload, context) -> CompletionHandlers.handle((C2SRequestChunkData) payload, context);
        }
        if (payloadClass == C2SFixArea.class) {
            return (payload, context) -> CompletionHandlers.handle((C2SFixArea) payload, context);
        }
        if (payloadClass == C2STickBlocks.class) {
            return (payload, context) -> CompletionHandlers.handle((C2STickBlocks) payload, context);
        }
        if (payloadClass == C2SSpawnEntity.class) {
            return (payload, context) -> CompletionHandlers.handle((C2SSpawnEntity) payload, context);
        }
        if (payloadClass == C2SSetNoPhysicalTrigger.class) {
            return (payload, context) -> CompletionHandlers.handle((C2SSetNoPhysicalTrigger) payload, context);
        }
        if (payloadClass == C2SSetTime.class) {
            return (payload, context) -> CompletionHandlers.handle((C2SSetTime) payload, context);
        }
        if (payloadClass == C2STeleport.class) {
            return (payload, context) -> CompletionHandlers.handle((C2STeleport) payload, context);
        }
        if (payloadClass == C2SSetFlySpeed.class) {
            return (payload, context) -> CompletionHandlers.handle((C2SSetFlySpeed) payload, context);
        }
        if (payloadClass == C2SSetGameMode.class) {
            return (payload, context) -> CompletionHandlers.handle((C2SSetGameMode) payload, context);
        }
        if (payloadClass == S2CResponseChunkData.class
                || payloadClass == S2CAddServerHeightmap.class
                || payloadClass == S2CEditorWarning.class
                || payloadClass == S2CCustomBlockSync.class) {
            return (payload, context) -> CompletionHandlers.logClientbound(payload.type().id().toString(), context);
        }
        throw new IllegalStateException(
                "no server handler for payload class " + payloadClass.getName());
    }

    private PayloadRegistration() {}
}
