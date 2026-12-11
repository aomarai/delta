package com.aomarai.delta.server;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.network.C2SOpRequest;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.server.OpAdmission.Input;
import com.aomarai.delta.server.OpAdmission.Rejection;

/**
 * Single source for the op audit-trail lines (§25.3): the network and
 * command channels format their reject and accept lines here, so the
 * field list cannot drift between them (each channel used to carry a
 * verbatim copy). Logging only — metrics and client replies stay at the
 * call sites. Structured lines carry the request id and never full
 * block-entity payloads (AGENTS.md L87).
 */
final class OpAudit {

    /** Suffix marking a command-channel line (§19.5). */
    static final String COMMAND_CHANNEL = " (command)";

    private OpAudit() {}

    /**
     * Logs one admission rejection — actor, request id, typed code and
     * every fact admission saw — BEFORE the client is told anything; the
     * log carries the detail the player-facing keys must not (§22.7).
     */
    static void rejected(String channel, String actorId, String actorName, long requestId,
            Input input, Rejection rejection) {
        DeltaMod.LOGGER.warn(
                "Delta op rejected{}: actor={} ({}) requestId={} code={} malformed={} "
                        + "protocolVersion={} (server={}) typeId={} schemaVersion={} "
                        + "registeredSchemaVersion={} selection=[{}, {}, {} -> {}, {}, {}] "
                        + "parameterBytes={} inFlight={} rateLimited={}",
                channel, actorId, actorName, requestId, rejection.code(),
                input.malformed(), input.protocolVersion(), DeltaProtocol.PROTOCOL_VERSION,
                input.operationTypeId(), input.operationSchemaVersion(),
                input.registeredSchemaVersion(),
                input.selection().minX(), input.selection().minY(), input.selection().minZ(),
                input.selection().maxX(), input.selection().maxY(), input.selection().maxZ(),
                input.parameterBytes(), input.inFlightJobs(), input.rateLimited());
    }

    /**
     * Logs one accepted request — actor, request id (correlating the
     * accept with any later rejection or completion of the same request)
     * and the operation facts.
     */
    static void accepted(String channel, String actorId, String actorName, long requestId,
            C2SOpRequest request) {
        Selection selection = request.selection();
        DeltaMod.LOGGER.info(
                "Delta op request accepted{}: actor={} ({}) requestId={} typeId={} "
                        + "schemaVersion={} flags={} selection=[{}, {}, {} -> {}, {}, {}] "
                        + "parameters={}B seed={} declaredEstimate={}",
                channel, actorId, actorName, requestId, request.operationTypeId(),
                request.operationSchemaVersion(), request.flags(),
                selection.minX(), selection.minY(), selection.minZ(),
                selection.maxX(), selection.maxY(), selection.maxZ(),
                request.parameters().length, request.seed(), request.declaredSizeEstimate());
    }
}
