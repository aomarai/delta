package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.network.DeltaProtocol;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Every rejection path of the pure admission decision (#44, §22.6) plus
 * the accept path: one test per typed code, the check-order guarantees
 * (malformed before everything, permissions before resource caps, the
 * global cap before the per-player one), the exclusive max-build-height
 * boundary, and the bypass hooks.
 *
 * <p>Volume cap: core caps constructible selections at 2^28 ≈ 268M blocks
 * (#47 — a generous guard, not a practical limit), so admission's default
 * cap is defense in depth against future uncapped shapes — and the seam
 * #47's config drives (DeltaConfig, §26.1 {@code limits.max_selection_blocks}). The
 * reachable "too large" path is tested with a lowered {@link OpAdmission.Limits}.
 */
class OpAdmissionTest {

    private static final int PROTOCOL = DeltaProtocol.PROTOCOL_VERSION;

    /** 16 × 189 × 16 = 48,384 blocks, inside overworld bounds. */
    private static final Selection SMALL = Selection.box(0, -64, 0, 15, 63, 15);

    private static OpAdmission.Input input(boolean malformed, int protocolVersion,
            int typeId, int schemaVersion, Integer registeredSchemaVersion,
            Selection selection, int parameterBytes, int inFlightJobs, boolean rateLimited,
            OpAdmission.PlayerFacts player, OpAdmission.WorldFacts world) {
        // activeJobs stays 0 (below the global cap); tests that drive the
        // server-wide count use inputWithActiveJobs below.
        return new OpAdmission.Input(malformed, protocolVersion, typeId, schemaVersion,
                registeredSchemaVersion, selection, parameterBytes, inFlightJobs, 0,
                rateLimited, player, world, OpAdmission.Limits.defaults());
    }

    private static OpAdmission.Input inputWithLimits(OpAdmission.Limits limits,
            Selection selection, boolean bypassLimits) {
        return new OpAdmission.Input(false, PROTOCOL, FillOperation.TYPE_ID,
                FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION, selection,
                0, 0, 0, false,
                new OpAdmission.PlayerFacts(1, false, false, false, true, bypassLimits, false),
                overworld(), limits);
    }

    /**
     * Input with an explicit server-wide active-job count — the global
     * backpressure cap tests (#47, §4.6). Operator/creative, small
     * selection, no other defects: only the caps under test can reject.
     */
    private static OpAdmission.Input inputWithActiveJobs(int activeJobs,
            OpAdmission.Limits limits) {
        return new OpAdmission.Input(false, PROTOCOL, FillOperation.TYPE_ID,
                FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION, SMALL, 0, 0,
                activeJobs, false, operatorCreative(), overworld(), limits);
    }

    private static OpAdmission.PlayerFacts operatorCreative() {
        return new OpAdmission.PlayerFacts(1, false, false, false, true, false, false);
    }

    private static OpAdmission.PlayerFacts operatorSurvival(boolean survivalNode) {
        return new OpAdmission.PlayerFacts(1, false, survivalNode, false, false, false, false);
    }

    private static OpAdmission.PlayerFacts nonOpCreative(boolean useNode) {
        return new OpAdmission.PlayerFacts(0, useNode, false, false, true, false, false);
    }

    private static OpAdmission.PlayerFacts nonOpSurvival() {
        return new OpAdmission.PlayerFacts(0, false, false, false, false, false, false);
    }

    private static OpAdmission.WorldFacts overworld() {
        // Overworld: [-64, 320), inside the border, unprotected.
        return new OpAdmission.WorldFacts(-64, 320, true, false);
    }

    @Test
    void acceptsWellFormedRequest() {
        Optional<OpAdmission.Rejection> rejection = OpAdmission.decide(
                input(false, PROTOCOL, FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                        FillOperation.SCHEMA_VERSION, SMALL, 0, 0, false,
                        operatorCreative(), overworld()));
        assertTrue(rejection.isEmpty(), "well-formed request must be accepted");
    }

    @Test
    void malformedInputIsRejectedFirst() {
        // Malformed wins over every other defect: nothing about the rest of
        // the request is trustworthy (§hard rule 4).
        Optional<OpAdmission.Rejection> rejection = OpAdmission.decide(
                input(true, 999, -1, -1, null, SMALL, 99_999, 99, true,
                        nonOpSurvival(), overworld()));
        OpAdmission.Rejection r = rejection.orElseThrow();
        assertEquals(ErrorCode.E_MALFORMED, r.code());
        // The no-hint contract for E_MALFORMED is pinned by DeltaMessagesTest.
    }

    @Test
    void protocolMismatchIsRejected() {
        Optional<OpAdmission.Rejection> rejection = OpAdmission.decide(
                input(false, PROTOCOL - 1, FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                        FillOperation.SCHEMA_VERSION, SMALL, 0, 0, false,
                        operatorCreative(), overworld()));
        OpAdmission.Rejection r = rejection.orElseThrow();
        assertEquals(ErrorCode.E_VERSION, r.code());
    }

    @Test
    void unknownOperationTypeIsMalformed() {
        // registeredSchemaVersion == null: the server does not know this op
        // id at all — malformed, not a version negotiation problem.
        Optional<OpAdmission.Rejection> rejection = OpAdmission.decide(
                input(false, PROTOCOL, 0xdeadbeef, 1, null, SMALL, 0, 0, false,
                        operatorCreative(), overworld()));
        assertEquals(ErrorCode.E_MALFORMED, rejection.orElseThrow().code());
    }

    @Test
    void schemaMismatchIsVersionError() {
        Optional<OpAdmission.Rejection> rejection = OpAdmission.decide(
                input(false, PROTOCOL, FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION + 1,
                        FillOperation.SCHEMA_VERSION, SMALL, 0, 0, false,
                        operatorCreative(), overworld()));
        assertEquals(ErrorCode.E_VERSION, rejection.orElseThrow().code());
    }

    @Test
    void oversizedParametersAreRejectedBeforeAnyWork() {
        Optional<OpAdmission.Rejection> rejection = OpAdmission.decide(
                input(false, PROTOCOL, FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                        FillOperation.SCHEMA_VERSION, SMALL,
                        OpAdmission.MAX_PARAMETER_BYTES + 1, 0, false,
                        operatorCreative(), overworld()));
        OpAdmission.Rejection r = rejection.orElseThrow();
        assertEquals(ErrorCode.E_TOO_LARGE, r.code());
    }

    @Test
    void parameterBytesExactlyAtCapAreAccepted() {
        Optional<OpAdmission.Rejection> rejection = OpAdmission.decide(
                input(false, PROTOCOL, FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                        FillOperation.SCHEMA_VERSION, SMALL,
                        OpAdmission.MAX_PARAMETER_BYTES, 0, false,
                        operatorCreative(), overworld()));
        assertTrue(rejection.isEmpty(), "the cap is inclusive");
    }

    @Test
    void selectionNearCoreConstructionCapPassesDefaultVolumeCheck() {
        // Core caps constructible selections at 2^28 ≈ 268M blocks (#47:
        // generous guard, not a practical limit). 836 × 384 × 836 =
        // 268,376,064 sits just under the cap and fits the overworld's
        // 384-layer build range. Admission's default cap matches that cap,
        // so valid selections pass — the reachable "too large" path is the
        // lowered-Limits test below, the seam #47's config drives.
        Selection nearCap = Selection.box(0, -64, 0, 835, 319, 835);
        assertTrue(nearCap.volumeUpperBound() <= OpAdmission.MAX_SELECTION_BLOCKS,
                "construction cap and admission cap must agree (§20.12)");
        assertTrue(OpAdmission.decide(input(false, PROTOCOL, FillOperation.TYPE_ID,
                FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION, nearCap, 0, 0,
                false, operatorCreative(), overworld())).isEmpty());
    }

    @Test
    void selectionUnderConfigurableLimitIsRejectedWhenConfigLowersIt() {
        // #47 seam: a server config below the core construction cap makes
        // the volume check reachable with real, validated selections.
        Optional<OpAdmission.Rejection> rejection = OpAdmission.decide(
                inputWithLimits(new OpAdmission.Limits(1_000L,
                        OpAdmission.MAX_PARAMETER_BYTES, OpAdmission.MAX_JOBS_PER_PLAYER,
                        OpAdmission.MAX_ACTIVE_JOBS),
                        SMALL, false));
        assertEquals(ErrorCode.E_TOO_LARGE, rejection.orElseThrow().code());
    }

    @Test
    void bypassLimitsSkipsTheVolumeCheck() {
        Optional<OpAdmission.Rejection> rejection = OpAdmission.decide(
                inputWithLimits(new OpAdmission.Limits(1_000L,
                        OpAdmission.MAX_PARAMETER_BYTES, OpAdmission.MAX_JOBS_PER_PLAYER,
                        OpAdmission.MAX_ACTIVE_JOBS),
                        SMALL, true));
        assertTrue(rejection.isEmpty(), "bypassLimits must skip the volume cap (M8 hook)");
    }

    @Test
    void selectionOutsideWorldBorderIsRejected() {
        OpAdmission.WorldFacts outsideBorder =
                new OpAdmission.WorldFacts(-64, 320, false, false);
        Optional<OpAdmission.Rejection> rejection = OpAdmission.decide(
                input(false, PROTOCOL, FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                        FillOperation.SCHEMA_VERSION, SMALL, 0, 0, false,
                        operatorCreative(), outsideBorder));
        OpAdmission.Rejection r = rejection.orElseThrow();
        assertEquals(ErrorCode.E_OUT_OF_WORLD, r.code());
    }

    @Test
    void selectionBelowMinBuildHeightIsRejected() {
        OpAdmission.WorldFacts world = new OpAdmission.WorldFacts(-64, 320, true, false);
        Selection below = Selection.box(0, -65, 0, 15, -64, 15);
        Optional<OpAdmission.Rejection> rejection = OpAdmission.decide(
                input(false, PROTOCOL, FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                        FillOperation.SCHEMA_VERSION, below, 0, 0, false,
                        operatorCreative(), world));
        assertEquals(ErrorCode.E_OUT_OF_WORLD, rejection.orElseThrow().code());
    }

    @Test
    void maxBuildHeightIsExclusive() {
        OpAdmission.WorldFacts world = new OpAdmission.WorldFacts(-64, 320, true, false);
        // maxY == 319 is the last valid layer; maxY == 320 is the first
        // invalid one (§21.2: overworld spans [-64, 320)).
        Selection topValid = Selection.box(0, 319, 0, 15, 319, 15);
        assertTrue(OpAdmission.decide(input(false, PROTOCOL, FillOperation.TYPE_ID,
                FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION, topValid, 0, 0,
                false, operatorCreative(), world)).isEmpty());
        Selection oneTooHigh = Selection.box(0, 320, 0, 15, 320, 15);
        assertEquals(ErrorCode.E_OUT_OF_WORLD, OpAdmission.decide(input(false, PROTOCOL,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION,
                oneTooHigh, 0, 0, false, operatorCreative(), world)).orElseThrow().code());
    }

    @Test
    void protectedRegionIsRejectedUnlessBypassed() {
        OpAdmission.WorldFacts protectedWorld =
                new OpAdmission.WorldFacts(-64, 320, true, true);
        Optional<OpAdmission.Rejection> rejection = OpAdmission.decide(
                input(false, PROTOCOL, FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                        FillOperation.SCHEMA_VERSION, SMALL, 0, 0, false,
                        operatorCreative(), protectedWorld));
        OpAdmission.Rejection r = rejection.orElseThrow();
        assertEquals(ErrorCode.E_PROTECTED, r.code());

        OpAdmission.PlayerFacts claimHolder =
                new OpAdmission.PlayerFacts(1, false, false, false, true, false, true);
        assertTrue(OpAdmission.decide(input(false, PROTOCOL, FillOperation.TYPE_ID,
                FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION, SMALL, 0, 0, false,
                claimHolder, protectedWorld)).isEmpty(),
                "bypassRegions must skip the protection check (M8 hook)");
    }

    @Test
    void plainSurvivalPlayerIsNotPermitted() {
        Optional<OpAdmission.Rejection> rejection = OpAdmission.decide(
                input(false, PROTOCOL, FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                        FillOperation.SCHEMA_VERSION, SMALL, 0, 0, false,
                        nonOpSurvival(), overworld()));
        OpAdmission.Rejection r = rejection.orElseThrow();
        assertEquals(ErrorCode.E_NOT_PERMITTED, r.code());
    }

    @Test
    void operatorLevelOneIsPermitted() {
        // §26.1 permissions.operator_level = Moderate: level 1 and above
        // pass the operator gate without a node.
        assertTrue(OpAdmission.decide(input(false, PROTOCOL, FillOperation.TYPE_ID,
                FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION, SMALL, 0, 0, false,
                operatorCreative(), overworld())).isEmpty());
        // Level 2 (GAMEMASTERS) passes the operator gate too; creative so
        // this isolates the gate from the survival one (tested below).
        OpAdmission.PlayerFacts moderator =
                new OpAdmission.PlayerFacts(2, false, false, false, true, false, false);
        assertTrue(OpAdmission.decide(input(false, PROTOCOL, FillOperation.TYPE_ID,
                FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION, SMALL, 0, 0, false,
                moderator, overworld())).isEmpty());
    }

    @Test
    void nonOpNeedsEditorUseNode() {
        assertTrue(OpAdmission.decide(input(false, PROTOCOL, FillOperation.TYPE_ID,
                FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION, SMALL, 0, 0, false,
                nonOpCreative(true), overworld())).isEmpty(),
                "delta:editor.use node grants the base permission");
        assertEquals(ErrorCode.E_NOT_PERMITTED, OpAdmission.decide(input(false, PROTOCOL,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION,
                SMALL, 0, 0, false, nonOpCreative(false), overworld())).orElseThrow().code());
    }

    @Test
    void historyUndoGateAcceptsNodeOrOperatorLevel() {
        // #61: undo is its own gate — the delta:editor.history.undo node
        // or a vanilla operator level, WITHOUT the creative gate
        // (§19.4 explicit grant, §19.5 trusted-operator default).
        assertTrue(OpAdmission.hasHistoryUndo(
                new OpAdmission.PlayerFacts(0, false, false, true, false, false, false)),
                "node holder at level 0 must pass");
        assertTrue(OpAdmission.hasHistoryUndo(
                new OpAdmission.PlayerFacts(1, false, false, false, false, false, false)),
                "level-1 operator without the node must pass");
        assertFalse(OpAdmission.hasHistoryUndo(
                new OpAdmission.PlayerFacts(0, false, false, false, true, false, false)),
                "level 0 without the node fails even in creative");
    }

    @Test
    void survivalPlayersNeedCreativeOrSurvivalNode() {
        // §26.1 permissions.require_creative = true.
        assertEquals(ErrorCode.E_NOT_PERMITTED, OpAdmission.decide(input(false, PROTOCOL,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION,
                SMALL, 0, 0, false, operatorSurvival(false), overworld())).orElseThrow().code(),
                "an operator in survival without the node still fails the creative gate");
        assertTrue(OpAdmission.decide(input(false, PROTOCOL, FillOperation.TYPE_ID,
                FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION, SMALL, 0, 0, false,
                operatorSurvival(true), overworld())).isEmpty(),
                "delta:editor.survival node lifts the creative gate");
    }

    @Test
    void inFlightJobsAtCapAreBusy() {
        Optional<OpAdmission.Rejection> rejection = OpAdmission.decide(
                input(false, PROTOCOL, FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                        FillOperation.SCHEMA_VERSION, SMALL, 0,
                        OpAdmission.MAX_JOBS_PER_PLAYER, false,
                        operatorCreative(), overworld()));
        OpAdmission.Rejection r = rejection.orElseThrow();
        assertEquals(ErrorCode.E_BUSY, r.code());
    }

    @Test
    void inFlightJobsBelowCapAreAccepted() {
        assertTrue(OpAdmission.decide(input(false, PROTOCOL, FillOperation.TYPE_ID,
                FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION, SMALL, 0,
                OpAdmission.MAX_JOBS_PER_PLAYER - 1, false,
                operatorCreative(), overworld())).isEmpty());
    }

    @Test
    void activeJobsAtCapAreBusy() {
        // §4.6 global memory/backpressure cap: with the server-wide active
        // job count at the cap, even a fresh player's request is refused
        // with the typed busy code. Leak-free by construction — decide() is
        // pure, and the handler returns before acquiring a slot or
        // submitting work when admission rejects.
        Optional<OpAdmission.Rejection> rejection = OpAdmission.decide(
                inputWithActiveJobs(OpAdmission.MAX_ACTIVE_JOBS,
                        OpAdmission.Limits.defaults()));
        OpAdmission.Rejection r = rejection.orElseThrow();
        assertEquals(ErrorCode.E_BUSY, r.code());
    }

    @Test
    void activeJobsBelowCapAreAccepted() {
        assertTrue(OpAdmission.decide(inputWithActiveJobs(
                OpAdmission.MAX_ACTIVE_JOBS - 1, OpAdmission.Limits.defaults())).isEmpty());
    }

    @Test
    void globalCapIsConfigurableLoweringItMakesTheCapReachable() {
        // #47 exit criterion: limits adjust without code changes. The same
        // active-job count that passes at the default cap (16) is refused
        // when config lowers the cap below it — the handler builds Limits
        // from delta-common.toml at request time.
        OpAdmission.Limits lowered = new OpAdmission.Limits(OpAdmission.MAX_SELECTION_BLOCKS,
                OpAdmission.MAX_PARAMETER_BYTES, OpAdmission.MAX_JOBS_PER_PLAYER, 2);
        assertEquals(ErrorCode.E_BUSY,
                OpAdmission.decide(inputWithActiveJobs(2, lowered)).orElseThrow().code());
        assertTrue(OpAdmission.decide(inputWithActiveJobs(1, lowered)).isEmpty(),
                "one job below the lowered cap is accepted");
    }

    @Test
    void globalCapCheckOrderPermissionsThenBusyBeforeQuota() {
        // A non-op at the global cap reports the permission failure first —
        // the most fundamental problem wins (§22.6).
        OpAdmission.Input nonOpAtCap = new OpAdmission.Input(false, PROTOCOL,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                FillOperation.SCHEMA_VERSION, SMALL, 0, 0,
                OpAdmission.MAX_ACTIVE_JOBS, false, nonOpSurvival(), overworld(),
                OpAdmission.Limits.defaults());
        assertEquals(ErrorCode.E_NOT_PERMITTED,
                OpAdmission.decide(nonOpAtCap).orElseThrow().code());
        // An operator at the global cap who is also rate-limited reports
        // busy — server saturation before the per-player quota.
        OpAdmission.Input opAtCapRateLimited = new OpAdmission.Input(false, PROTOCOL,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                FillOperation.SCHEMA_VERSION, SMALL, 0, 0,
                OpAdmission.MAX_ACTIVE_JOBS, true, operatorCreative(), overworld(),
                OpAdmission.Limits.defaults());
        assertEquals(ErrorCode.E_BUSY,
                OpAdmission.decide(opAtCapRateLimited).orElseThrow().code());
    }

    @Test
    void rateLimitedRequestIsQuotaRejected() {
        Optional<OpAdmission.Rejection> rejection = OpAdmission.decide(
                input(false, PROTOCOL, FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                        FillOperation.SCHEMA_VERSION, SMALL, 0, 0, true,
                        operatorCreative(), overworld()));
        OpAdmission.Rejection r = rejection.orElseThrow();
        assertEquals(ErrorCode.E_QUOTA, r.code());
    }

    @Test
    void checkOrderIsPermissionsBeforeResourceCaps() {
        // A non-op who is also at the job cap and rate-limited reports the
        // permission failure — the most fundamental problem first (§22.6).
        assertEquals(ErrorCode.E_NOT_PERMITTED, OpAdmission.decide(input(false, PROTOCOL,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION,
                SMALL, 0, OpAdmission.MAX_JOBS_PER_PLAYER, true,
                nonOpSurvival(), overworld())).orElseThrow().code());
        // An operator at the job cap who is also rate-limited reports busy.
        assertEquals(ErrorCode.E_BUSY, OpAdmission.decide(input(false, PROTOCOL,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION,
                SMALL, 0, OpAdmission.MAX_JOBS_PER_PLAYER, true,
                operatorCreative(), overworld())).orElseThrow().code());
    }

    @Test
    void hasEditorUseGatesQueriesWithoutTheCreativeGate() {
        // §19.5: /edit status and /edit cancel require editor.use only —
        // the creative gate (REQUIRE_CREATIVE) applies to mutations, not
        // queries.
        assertTrue(OpAdmission.hasEditorUse(operatorCreative()),
                "operator level passes the base gate");
        assertTrue(OpAdmission.hasEditorUse(nonOpCreative(true)),
                "the editor.use node passes the base gate");
        assertFalse(OpAdmission.hasEditorUse(nonOpSurvival()),
                "a plain player fails the base gate");
        assertTrue(OpAdmission.hasEditorUse(operatorSurvival(false)),
                "an operator in survival passes — no creative gate on queries");
    }

    @Test
    void hasMutationGatesExactlyLikeDecide() {
        // #135: command-side cut/paste gate through the same editor.use +
        // creative pair decide() applies — one truth, no drift between
        // the command channel and the network channel (§19.4, §26.1).
        assertTrue(OpAdmission.hasMutation(operatorCreative()),
                "operator creative passes");
        assertTrue(OpAdmission.hasMutation(nonOpCreative(true)),
                "the editor.use node with creative passes");
        assertFalse(OpAdmission.hasMutation(nonOpCreative(false)),
                "creative without the base permission fails");
        assertFalse(OpAdmission.hasMutation(nonOpSurvival()),
                "a plain player fails");
        assertFalse(OpAdmission.hasMutation(operatorSurvival(false)),
                "an operator in survival without the node fails the creative gate");
        assertTrue(OpAdmission.hasMutation(operatorSurvival(true)),
                "the survival node passes the creative gate");
    }
}
