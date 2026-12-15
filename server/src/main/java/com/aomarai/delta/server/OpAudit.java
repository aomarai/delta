package com.aomarai.delta.server;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.ErrorCode;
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
 * block-entity payloads (AGENTS.md L87). Every rendered record goes to
 * the mod logger AND the dedicated audit file ({@link AuditLog}, §25.3
 * — #146): rendered once here, so the two sinks cannot drift.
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
        String line = String.format(
                "Delta op rejected%s: actor=%s (%s) requestId=%s code=%s malformed=%s "
                        + "protocolVersion=%s (server=%s) typeId=%s schemaVersion=%s "
                        + "registeredSchemaVersion=%s selection=[%s, %s, %s -> %s, %s, %s] "
                        + "parameterBytes=%s inFlight=%s rateLimited=%s bypassUsed=%s",
                channel, actorId, actorName, requestId, rejection.code(),
                input.malformed(), input.protocolVersion(), DeltaProtocol.PROTOCOL_VERSION,
                input.operationTypeId(), input.operationSchemaVersion(),
                input.registeredSchemaVersion(),
                input.selection().minX(), input.selection().minY(), input.selection().minZ(),
                input.selection().maxX(), input.selection().maxY(), input.selection().maxZ(),
                input.parameterBytes(), input.inFlightJobs(), input.rateLimited(),
                bypassUsed(input));
        DeltaMod.LOGGER.warn(line);
        AuditLog.INSTANCE.record(line);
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
        String line = String.format(
                "Delta op request accepted%s: actor=%s (%s) requestId=%s typeId=%s "
                        + "schemaVersion=%s flags=%s selection=[%s, %s, %s -> %s, %s, %s] "
                        + "parameters=%sB seed=%s declaredEstimate=%s bypassUsed=%s",
                channel, actorId, actorName, requestId, request.operationTypeId(),
                request.operationSchemaVersion(), request.flags(),
                selection.minX(), selection.minY(), selection.minZ(),
                selection.maxX(), selection.maxY(), selection.maxZ(),
                request.parameters().length, request.seed(), request.declaredSizeEstimate(),
                bypassUsed);
        DeltaMod.LOGGER.info(line);
        AuditLog.INSTANCE.record(line);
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

    /**
     * §25.3 completion record (#146), written by {@link OpJob} at the
     * terminal reply: counts, the block-entity blob totals and the
     * duration at the decision point — never per tick (L87). The actor
     * name rides the owner's online profile (a fabricated or offline
     * owner shows "-"); the selection/bbox for the same requestId rides
     * the accepted line — §25.3's correlation contract joins them.
     */
    static void completed(String actorId, String actorName, long requestId, String toolKey,
            String dimension, long blocksChanged, int bePlaced, int beRestored,
            long durationMs) {
        record("Delta op completed: actor=%s (%s) requestId=%s action=%s dimension=%s "
                + "blocksChanged=%s bePlaced=%s beRestored=%s outcome=completed durationMs=%s",
                actorId, actorName, requestId, toolKey == null ? "-" : toolKey, dimension,
                blocksChanged, bePlaced, beRestored, durationMs);
    }

    /**
     * §25.3 terminal record (#146) for a job that ended in failure or
     * cancellation — the outcome word plus the typed code is the
     * "rejected+code / cancelled / failed" field of the §25.3 notes.
     */
    static void failed(String actorId, String actorName, long requestId, String toolKey,
            String dimension, long blocksDone, ErrorCode code, long durationMs,
            boolean cancelled) {
        String outcome = cancelled ? "cancelled" : "failed";
        record("Delta op %s: actor=%s (%s) requestId=%s action=%s dimension=%s "
                + "blocksChanged=%s outcome=%s code=%s durationMs=%s",
                outcome, actorId, actorName, requestId, toolKey == null ? "-" : toolKey,
                dimension, blocksDone, outcome, code, durationMs);
    }

    /**
     * §25.3 administrative-action record (#146): the §19.5 rows that
     * mutate state (reload, purge, undoing another player's history).
     * Read-only admin rows (queue/metrics/audit/history-inspect) are
     * NOT audited — a query is not an action, and auditing queries
     * would drown the trail in reads.
     */
    static void admin(String actorId, String actorName, String action, String outcome) {
        record("Delta admin action: actor=%s (%s) action=%s outcome=%s",
                actorId, actorName, action, outcome);
    }

    private static void record(String format, Object... args) {
        String line = String.format(format, args);
        DeltaMod.LOGGER.info(line);
        AuditLog.INSTANCE.record(line);
    }
}
