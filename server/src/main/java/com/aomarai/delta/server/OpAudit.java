package com.aomarai.delta.server;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.network.C2SOpRequest;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.server.OpAdmission.Input;
import com.aomarai.delta.server.OpAdmission.Limits;
import com.aomarai.delta.server.OpAdmission.PermissionSettings;
import com.aomarai.delta.server.OpAdmission.PlayerFacts;
import com.aomarai.delta.server.OpAdmission.Rejection;
import com.aomarai.delta.server.OpAdmission.WorldFacts;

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
                        + "parameterBytes={} inFlight={} rateLimited={} bypassUsed={}",
                channel, actorId, actorName, requestId, rejection.code(),
                input.malformed(), input.protocolVersion(), DeltaProtocol.PROTOCOL_VERSION,
                input.operationTypeId(), input.operationSchemaVersion(),
                input.registeredSchemaVersion(),
                input.selection().minX(), input.selection().minY(), input.selection().minZ(),
                input.selection().maxX(), input.selection().maxY(), input.selection().maxZ(),
                input.parameterBytes(), input.inFlightJobs(), input.rateLimited(),
                bypassUsed(input));
    }

    /**
     * Logs one accepted request — actor, request id (correlating the
     * accept with any later rejection or completion of the same request),
     * the operation facts, and the §25.3 "Flags: Bypass used" segment
     * ({@link #bypassFlags}: the caller holds the facts, so it passes the
     * rendered value — the two channels cannot drift on its shape).
     */
    static void accepted(String channel, String actorId, String actorName, long requestId,
            C2SOpRequest request, String bypassUsed) {
        Selection selection = request.selection();
        DeltaMod.LOGGER.info(
                "Delta op request accepted{}: actor={} ({}) requestId={} typeId={} "
                        + "schemaVersion={} flags={} selection=[{}, {}, {} -> {}, {}, {}] "
                        + "parameters={}B seed={} declaredEstimate={} bypassUsed={}",
                channel, actorId, actorName, requestId, request.operationTypeId(),
                request.operationSchemaVersion(), request.flags(),
                selection.minX(), selection.minY(), selection.minZ(),
                selection.maxX(), selection.maxY(), selection.maxZ(),
                request.parameters().length, request.seed(), request.declaredSizeEstimate(),
                bypassUsed);
    }

    /**
     * Renders the §25.3 "Flags: Bypass used" segment: {@code "-"} when no
     * bypass fired, otherwise the exercised bypasses — {@code "limits"},
     * {@code "regions"} or {@code "limits,regions"}.
     */
    static String bypassFlags(boolean limitsExercised, boolean regionsExercised) {
        if (!limitsExercised) {
            return regionsExercised ? "regions" : "-";
        }
        return regionsExercised ? "limits,regions" : "limits";
    }

    /**
     * Which bypasses the admission facts exercised (§25.3): granted AND
     * the condition the check would have refused was true. A granted but
     * untriggered bypass is not "used".
     */
    static String bypassUsed(Input input) {
        return bypassUsed(input.player(), input.policy(), input.selection(), input.world(),
                input.limits());
    }

    /** The {@link #bypassUsed(Input)} shape for callers holding the pieces. */
    static String bypassUsed(PlayerFacts facts, PermissionSettings policy, Selection selection,
            WorldFacts world, Limits limits) {
        return bypassFlags(
                OpAdmission.bypassLimits(facts, policy)
                        && selection.volumeUpperBound() > limits.maxSelectionBlocks(),
                OpAdmission.bypassRegions(facts, policy) && world.regionProtected());
    }
}
