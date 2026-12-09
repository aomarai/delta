package com.aomarai.delta.network;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.Selection;
import java.util.Optional;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Server-side handler for {@link C2SOpRequest} (§20.5).
 *
 * <p>#43 stub: logs the request and replies accept → progress → complete
 * with zero blocks, so the full client↔server payload loop is exercised
 * end to end. #44 adds validation and #45 replaces this with the real
 * single-tick job pipeline; nothing here applies world changes.
 */
public final class OpRequestHandler {

    private OpRequestHandler() {}

    public static void handle(C2SOpRequest payload, IPayloadContext context) {
        if (payload.protocolVersion() != DeltaProtocol.PROTOCOL_VERSION) {
            context.reply(new S2COpRejected(DeltaProtocol.PROTOCOL_VERSION, payload.requestId(),
                    ErrorCode.E_VERSION,
                    "Delta protocol version mismatch: expected " + DeltaProtocol.PROTOCOL_VERSION
                            + ", got " + payload.protocolVersion(),
                    Optional.empty()));
            return;
        }
        Selection selection = payload.selection();
        DeltaMod.LOGGER.info(
                "Delta op request: player={} typeId={} schemaVersion={} flags={} "
                        + "selection=[{}, {}, {} -> {}, {}, {}] parameters={}B seed={} declaredEstimate={}",
                context.player().getName().getString(),
                payload.operationTypeId(),
                payload.operationSchemaVersion(),
                payload.flags(),
                selection.minX(), selection.minY(), selection.minZ(),
                selection.maxX(), selection.maxY(), selection.maxZ(),
                payload.parameters().length, payload.seed(), payload.declaredSizeEstimate());

        // Stub pipeline: no validation, no application yet (#44, #45). The
        // zeros keep the exchange well-formed so the client observes a
        // complete accept → progress → completion sequence.
        long requestId = payload.requestId();
        context.reply(new S2COpAccepted(DeltaProtocol.PROTOCOL_VERSION, requestId, 0L));
        context.reply(new S2CProgress(DeltaProtocol.PROTOCOL_VERSION, requestId, 0L, 0L));
        context.reply(new S2COpCompleted(DeltaProtocol.PROTOCOL_VERSION, requestId, 0L, 0L));
    }
}
