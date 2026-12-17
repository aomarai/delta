package com.aomarai.delta.network;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.slf4j.Logger;

/**
 * The side-safe handler for the four op-lifecycle payloads (#151): keeps
 * the dev-verification debug line of {@link S2COpsLogger} and additionally
 * enqueues the structured {@link DeltaFeedback} projection for the
 * receiving client's editor UI to drain (§32.12). {@link
 * S2CClipboardStatus} stays with {@link S2COpsLogger} — its UI consumer is
 * the clipboard upload path (UI4), not the P0 tool surface.
 *
 * <p>Side-safe on both dists: these payloads are server-to-client only,
 * so a dedicated server never runs this handler. A connection without a
 * player (never expected for play-to-client deltas) is logged and
 * skipped — there is no UUID to key the queue with.
 */
public final class OpFeedbackHandler {

    private static final Logger LOGGER = LogUtils.getLogger();

    private OpFeedbackHandler() {}

    public static void handle(CustomPacketPayload payload, IPayloadContext context) {
        // Same debug line as the logger it replaces — dev observability is
        // unchanged (§hard rule 8: never drop a payload silently).
        LOGGER.debug("Delta s2c payload received: {} (player={})",
                payload.type().id(),
                context.player() == null ? "?" : context.player().getName().getString());
        if (context.player() == null) {
            return;
        }
        UUID player = context.player().getUUID();
        if (payload instanceof S2COpAccepted accepted) {
            DeltaFeedbackQueue.offer(player, new DeltaFeedback.OpAccepted(
                    accepted.requestId(), accepted.estimatedCostBlocks()));
        } else if (payload instanceof S2CProgress progress) {
            DeltaFeedbackQueue.offer(player, new DeltaFeedback.OpProgress(
                    progress.requestId(), progress.blocksDone(), progress.blocksTotal(),
                    progress.phase()));
        } else if (payload instanceof S2COpCompleted completed) {
            DeltaFeedbackQueue.offer(player, new DeltaFeedback.OpCompleted(
                    completed.requestId(), completed.blocksChanged(),
                    completed.elapsedMillis()));
        } else if (payload instanceof S2COpRejected rejected) {
            DeltaFeedbackQueue.offer(player, new DeltaFeedback.OpRejected(
                    rejected.requestId(), rejected.errorCode()));
        } else if (payload instanceof S2CEditEstimate estimate) {
            // The confirm dialog's input (#152 UI4): the estimate projection
            // rides the same main-thread queue as the op lifecycle.
            DeltaFeedbackQueue.offer(player, new DeltaFeedback.EditEstimate(
                    estimate.requestId(), estimate.estimatedBlocks(),
                    estimate.sectionCount(), estimate.chunksToLoad(),
                    estimate.blockEntities(), estimate.undoSpaceBytes(),
                    estimate.etaMillis(), estimate.warnings()));
        }
        // Unreachable from the registration table (handlerFor pairs these
        // five classes only); an unknown payload here would be a wiring
        // bug caught at startup, not silently dropped.
    }
}
