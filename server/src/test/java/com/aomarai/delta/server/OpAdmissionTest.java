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
 * boundary, and the §19.4 permission resolution (#144): the per-tool
 * gates, the config-driven operator/admin levels, the creative matrix
 * and the bypass hooks.
 *
 * <p>Volume cap: core caps constructible selections at 2^28 ≈ 268M blocks
 * (#47 — a generous guard, not a practical limit), so admission's default
 * cap is defense in depth against future uncapped shapes — and the seam
 * #47's config drives (DeltaConfig, §26.1 {@code limits.max_selection_blocks}). The
 * reachable "too large" path is tested with a lowered {@link OpAdmission.Limits}.
 *
 * <p>Policy: every decision runs against {@link #DEFAULT_POLICY} — the
 * §26.1 defaults (operator level 1 = Moderate, require-creative true) plus
 * the §19.4 admin-level extension (4 = OWNERS). The config-driven tests
 * raise or relax those values and pin that the GATES, not the facts,
 * carry the difference.
 */
class OpAdmissionTest {

    private static final int PROTOCOL = DeltaProtocol.PROTOCOL_VERSION;

    /** §26.1 defaults + the §19.4 admin-level extension (#144). */
    private static final OpAdmission.PermissionSettings DEFAULT_POLICY =
            new OpAdmission.PermissionSettings(1, true, 4);

    /** 16 × 128 × 16 = 32,768 blocks, inside overworld bounds. */
    private static final Selection SMALL = Selection.box(0, -64, 0, 15, 63, 15);

    private static OpAdmission.Input input(boolean malformed, int protocolVersion,
            int typeId, int schemaVersion, Integer registeredSchemaVersion,
            Selection selection, int parameterBytes, int inFlightJobs, boolean rateLimited,
            OpAdmission.PlayerFacts player, OpAdmission.WorldFacts world) {
        // activeJobs stays 0 (below the global cap); tests that drive the
        // server-wide count use inputWithActiveJobs below.
        return new OpAdmission.Input(malformed, protocolVersion, typeId, schemaVersion,
                registeredSchemaVersion, selection, parameterBytes, inFlightJobs, 0,
                rateLimited, player, world, OpAdmission.Limits.defaults(), DEFAULT_POLICY);
    }

    /**
     * The small in-world input shape under a CUSTOM policy — the §26.1
     * config-matrix tests (#144): only the gate under test can reject.
     */
    private static OpAdmission.Input inputUnderPolicy(OpAdmission.PermissionSettings policy,
            OpAdmission.PlayerFacts player) {
        return new OpAdmission.Input(false, PROTOCOL, FillOperation.TYPE_ID,
                FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION, SMALL, 0, 0, 0,
                false, player, overworld(), OpAdmission.Limits.defaults(), policy);
    }

    private static OpAdmission.Input inputWithLimits(OpAdmission.Limits limits,
            Selection selection, boolean bypassLimitsNode) {
        return new OpAdmission.Input(false, PROTOCOL, FillOperation.TYPE_ID,
                FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION, selection,
                0, 0, 0, false,
                new OpAdmission.PlayerFacts(1, false, false, false, false, false,
                        bypassLimitsNode, false, true),
                overworld(), limits, DEFAULT_POLICY);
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
                activeJobs, false, operatorCreative(), overworld(), limits, DEFAULT_POLICY);
    }

    private static OpAdmission.PlayerFacts operatorCreative() {
        return new OpAdmission.PlayerFacts(1, false, false, false, false, false, false,
                false, true);
    }

    private static OpAdmission.PlayerFacts operatorSurvival(boolean survivalNode) {
        return new OpAdmission.PlayerFacts(1, false, survivalNode, false, false, false, false,
                false, false);
    }

    private static OpAdmission.PlayerFacts nonOpCreative(boolean useNode) {
        return new OpAdmission.PlayerFacts(0, useNode, false, false, false, false, false,
                false, true);
    }

    /**
     * The explicit-grant mutation holder (#144): level 0 with the base
     * {@code editor.use} node AND a tool node — the pair hasMutation
     * requires below the operator level.
     */
    private static OpAdmission.PlayerFacts nodeHolderCreative() {
        return new OpAdmission.PlayerFacts(0, true, false, false, false, true, false, false,
                true);
    }

    private static OpAdmission.PlayerFacts nonOpSurvival() {
        return new OpAdmission.PlayerFacts(0, false, false, false, false, false, false,
                false, false);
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
        assertTrue(rejection.isEmpty(),
                "the bypass.limits node must skip the volume cap (§19.4, #144)");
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

        // #144: the hook resolves like every grant — the explicit node
        // here; the admin-level route is pinned by bypassResolvesVia… below.
        OpAdmission.PlayerFacts claimHolder =
                new OpAdmission.PlayerFacts(1, false, false, false, false, false, false,
                        true, true);
        assertTrue(OpAdmission.decide(input(false, PROTOCOL, FillOperation.TYPE_ID,
                FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION, SMALL, 0, 0, false,
                claimHolder, protectedWorld)).isEmpty(),
                "the bypass.regions node must skip the protection check (§19.4, #144)");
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
        // pass the operator gate without a node — including the per-tool
        // gate (#144: the level default resolves every tool).
        assertTrue(OpAdmission.decide(input(false, PROTOCOL, FillOperation.TYPE_ID,
                FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION, SMALL, 0, 0, false,
                operatorCreative(), overworld())).isEmpty());
        // Level 2 (GAMEMASTERS) passes the operator gate too; creative so
        // this isolates the gate from the survival one (tested below).
        OpAdmission.PlayerFacts moderator =
                new OpAdmission.PlayerFacts(2, false, false, false, false, false, false,
                        false, true);
        assertTrue(OpAdmission.decide(input(false, PROTOCOL, FillOperation.TYPE_ID,
                FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION, SMALL, 0, 0, false,
                moderator, overworld())).isEmpty());
    }

    @Test
    void nonOpNeedsEditorUseNode() {
        // §19.4: the use node grants the BASE permission — queries
        // (status, cancel) pass on it alone.
        assertTrue(OpAdmission.hasEditorUse(nonOpCreative(true), DEFAULT_POLICY),
                "delta:editor.use node grants the base permission");
        assertFalse(OpAdmission.hasEditorUse(nonOpSurvival(), DEFAULT_POLICY),
                "a plain player fails the base gate");
        // #144: mutations now ALSO need the per-tool gate — the use node
        // alone no longer carries a fill.
        assertEquals(ErrorCode.E_NOT_PERMITTED, OpAdmission.decide(input(false, PROTOCOL,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION, FillOperation.SCHEMA_VERSION,
                SMALL, 0, 0, false, nonOpCreative(true), overworld())).orElseThrow().code());
    }

    @Test
    void toolNodeGrantsMutationToNonOperator() {
        // #144 §19.4/§19.5: use + tool node at level 0 passes the
        // mutation gate — the explicit-grant route to a mutation.
        assertTrue(OpAdmission.decide(inputUnderPolicy(DEFAULT_POLICY, nodeHolderCreative()))
                .isEmpty(), "use + tool node at level 0 must pass");
    }

    @Test
    void toolNodeWithoutUseNodeFailsMutation() {
        // The other half of the pair: hasMutation requires BOTH the base
        // permission and the tool gate — a tool node alone denies.
        OpAdmission.PlayerFacts toolOnly = new OpAdmission.PlayerFacts(0, false, false, false,
                false, true, false, false, true);
        assertEquals(ErrorCode.E_NOT_PERMITTED,
                OpAdmission.decide(inputUnderPolicy(DEFAULT_POLICY, toolOnly)).orElseThrow()
                        .code());
    }

    @Test
    void toolGrantedIsPureNodeOrOperatorLevel() {
        // §19.4 resolution order, pure: explicit node OR operator level.
        assertTrue(OpAdmission.toolGranted(true, 0, DEFAULT_POLICY), "node passes at level 0");
        assertTrue(OpAdmission.toolGranted(false, 1, DEFAULT_POLICY), "operator level passes");
        assertFalse(OpAdmission.toolGranted(false, 0, DEFAULT_POLICY),
                "neither node nor level fails");
        // The configured operator level drives the gate, not a constant:
        // raised to 2, level 1 fails without a node.
        OpAdmission.PermissionSettings raised = new OpAdmission.PermissionSettings(2, true, 4);
        assertFalse(OpAdmission.toolGranted(false, 1, raised),
                "level 1 fails when operator_level is configured to 2");
        assertFalse(OpAdmission.hasEditorUse(operatorCreative(), raised),
                "the same policy raises the base gate");
        assertTrue(OpAdmission.toolGranted(true, 1, raised),
                "the node route is unaffected by the level config");
    }

    @Test
    void requireCreativeFalseLiftsTheCreativeGate() {
        // §26.1 permissions.require_creative = false: the creative gate
        // stops binding — survival players pass without the node.
        OpAdmission.PermissionSettings open = new OpAdmission.PermissionSettings(1, false, 4);
        assertTrue(OpAdmission.decide(inputUnderPolicy(open, operatorSurvival(false))).isEmpty(),
                "an operator in survival passes when require_creative is false");
        // The gate lifts the CREATIVE half only — the base permission and
        // the tool gate still bind a plain player.
        assertEquals(ErrorCode.E_NOT_PERMITTED,
                OpAdmission.decide(inputUnderPolicy(open, nonOpSurvival())).orElseThrow().code(),
                "require_creative false does not grant the base permission");
        // Survival-equivalent modes (#144 gamemode matrix): a level-0
        // player with the nodes passes on the node route alone.
        OpAdmission.PlayerFacts nodeSurvival = new OpAdmission.PlayerFacts(0, true, false,
                false, false, true, false, false, false);
        assertTrue(OpAdmission.decide(inputUnderPolicy(open, nodeSurvival)).isEmpty(),
                "node holder in survival passes when require_creative is false");
    }

    @Test
    void bypassResolvesViaNodeOrAdminLevel() {
        // #144: the bypass hooks resolve like every grant — explicit node
        // OR an admin level at/above the configured admin_level (§19.4
        // node table: Admins default).
        OpAdmission.Limits tiny = new OpAdmission.Limits(1_000L,
                OpAdmission.MAX_PARAMETER_BYTES, OpAdmission.MAX_JOBS_PER_PLAYER,
                OpAdmission.MAX_ACTIVE_JOBS);
        // SMALL is 32,768 cells — far over the 1,000 cap.
        // Level 0 + the node passes.
        OpAdmission.PlayerFacts nodeBypass = new OpAdmission.PlayerFacts(0, true, false, false,
                false, true, true, false, true);
        assertTrue(OpAdmission.decide(new OpAdmission.Input(false, PROTOCOL,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                FillOperation.SCHEMA_VERSION, SMALL, 0, 0, 0, false, nodeBypass, overworld(),
                tiny, DEFAULT_POLICY)).isEmpty(),
                "the bypass node at level 0 skips the volume cap");
        // Admin level passes without any node.
        OpAdmission.PlayerFacts admin = new OpAdmission.PlayerFacts(4, false, false, false,
                false, false, false, false, true);
        assertTrue(OpAdmission.decide(new OpAdmission.Input(false, PROTOCOL,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                FillOperation.SCHEMA_VERSION, SMALL, 0, 0, 0, false, admin, overworld(),
                tiny, DEFAULT_POLICY)).isEmpty(),
                "the admin level skips the volume cap without a node");
        // Operator level BELOW admin_level, no node: the cap binds.
        OpAdmission.PlayerFacts operatorNoNode = new OpAdmission.PlayerFacts(1, false, false,
                false, false, false, false, false, true);
        assertEquals(ErrorCode.E_TOO_LARGE, OpAdmission.decide(new OpAdmission.Input(false,
                PROTOCOL, FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                FillOperation.SCHEMA_VERSION, SMALL, 0, 0, 0, false, operatorNoNode,
                overworld(), tiny, DEFAULT_POLICY)).orElseThrow().code(),
                "operator level below admin_level does not bypass");
        // The configured admin level drives the gate: lowered to 2, the
        // level-2 actor bypasses without a node.
        OpAdmission.PermissionSettings loweredAdmin =
                new OpAdmission.PermissionSettings(1, true, 2);
        OpAdmission.PlayerFacts level2 = new OpAdmission.PlayerFacts(2, false, false, false,
                false, false, false, false, true);
        assertTrue(OpAdmission.decide(new OpAdmission.Input(false, PROTOCOL,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                FillOperation.SCHEMA_VERSION, SMALL, 0, 0, 0, false, level2, overworld(),
                tiny, loweredAdmin)).isEmpty(),
                "level 2 bypasses when admin_level is configured to 2");
    }

    @Test
    void historyUndoGateAcceptsNodeOrOperatorLevel() {
        // #61: undo is its own gate — the delta:editor.history.undo node
        // or a vanilla operator level, WITHOUT the creative gate
        // (§19.4 explicit grant, §19.5 trusted-operator default).
        assertTrue(OpAdmission.hasHistoryUndo(
                new OpAdmission.PlayerFacts(0, false, false, true, false, false, false,
                        false, false), DEFAULT_POLICY),
                "node holder at level 0 must pass");
        assertTrue(OpAdmission.hasHistoryUndo(
                new OpAdmission.PlayerFacts(1, false, false, false, false, false, false,
                        false, false), DEFAULT_POLICY),
                "level-1 operator without the node must pass");
        assertFalse(OpAdmission.hasHistoryUndo(
                new OpAdmission.PlayerFacts(0, false, false, false, false, false, false,
                        false, true), DEFAULT_POLICY),
                "level 0 without the node fails even in creative");
    }

    @Test
    void historyOthersResolvesViaNodeOrAdminLevel() {
        // #144 lands the resolution the M8-C admin tooling (#146)
        // consumes: the explicit node OR an admin level (§19.4).
        OpAdmission.PlayerFacts nodeHolder = new OpAdmission.PlayerFacts(0, true, false, false,
                true, false, false, false, true);
        assertTrue(OpAdmission.hasHistoryOthers(nodeHolder, DEFAULT_POLICY),
                "the history.others node at level 0 passes");
        OpAdmission.PlayerFacts admin = new OpAdmission.PlayerFacts(4, false, false, false,
                false, false, false, false, true);
        assertTrue(OpAdmission.hasHistoryOthers(admin, DEFAULT_POLICY),
                "the admin level passes without the node");
        assertFalse(OpAdmission.hasHistoryOthers(operatorCreative(), DEFAULT_POLICY),
                "operator level below admin_level fails");
        // The configured admin level drives the gate.
        OpAdmission.PermissionSettings loweredAdmin =
                new OpAdmission.PermissionSettings(1, true, 2);
        assertTrue(OpAdmission.hasHistoryOthers(
                new OpAdmission.PlayerFacts(2, false, false, false, false, false, false,
                        false, true), loweredAdmin),
                "level 2 passes when admin_level is configured to 2");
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
                OpAdmission.Limits.defaults(), DEFAULT_POLICY);
        assertEquals(ErrorCode.E_NOT_PERMITTED,
                OpAdmission.decide(nonOpAtCap).orElseThrow().code());
        // An operator at the global cap who is also rate-limited reports
        // busy — server saturation before the per-player quota.
        OpAdmission.Input opAtCapRateLimited = new OpAdmission.Input(false, PROTOCOL,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                FillOperation.SCHEMA_VERSION, SMALL, 0, 0,
                OpAdmission.MAX_ACTIVE_JOBS, true, operatorCreative(), overworld(),
                OpAdmission.Limits.defaults(), DEFAULT_POLICY);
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
        // the creative gate applies to mutations, not queries.
        assertTrue(OpAdmission.hasEditorUse(operatorCreative(), DEFAULT_POLICY),
                "operator level passes the base gate");
        assertTrue(OpAdmission.hasEditorUse(nonOpCreative(true), DEFAULT_POLICY),
                "the editor.use node passes the base gate");
        assertFalse(OpAdmission.hasEditorUse(nonOpSurvival(), DEFAULT_POLICY),
                "a plain player fails the base gate");
        assertTrue(OpAdmission.hasEditorUse(operatorSurvival(false), DEFAULT_POLICY),
                "an operator in survival passes — no creative gate on queries");
    }

    @Test
    void hasMutationGatesExactlyLikeDecide() {
        // #135/#144: command-side cut/paste and network fills gate through
        // the same use + tool + creative triple decide() applies — one
        // truth, no drift between the channels (§19.4, §26.1).
        assertTrue(OpAdmission.hasMutation(operatorCreative(), DEFAULT_POLICY),
                "operator creative passes — the level resolves every tool");
        assertTrue(OpAdmission.hasMutation(nodeHolderCreative(), DEFAULT_POLICY),
                "the use node WITH a tool node passes");
        assertFalse(OpAdmission.hasMutation(nonOpCreative(true), DEFAULT_POLICY),
                "creative with the use node but no tool node fails (#144)");
        assertFalse(OpAdmission.hasMutation(nonOpCreative(false), DEFAULT_POLICY),
                "creative without the base permission fails");
        assertFalse(OpAdmission.hasMutation(nonOpSurvival(), DEFAULT_POLICY),
                "a plain player fails");
        assertFalse(OpAdmission.hasMutation(operatorSurvival(false), DEFAULT_POLICY),
                "an operator in survival without the node fails the creative gate");
        assertTrue(OpAdmission.hasMutation(operatorSurvival(true), DEFAULT_POLICY),
                "the survival node passes the creative gate");
    }

    @Test
    void adminTierGateIsLevelOnly() {
        // #146: queue/metrics/audit/reload gate on the admin TIER —
        // level ≥ admin_level; §19.4's node table defines no node for
        // them, so no facts route passes but the level itself.
        assertTrue(OpAdmission.hasAdminTier(new OpAdmission.PlayerFacts(4, false, false,
                false, false, false, false, false, false), DEFAULT_POLICY),
                "level 4 = admin_level passes");
        assertFalse(OpAdmission.hasAdminTier(new OpAdmission.PlayerFacts(3, false, false,
                false, false, false, false, false, false), DEFAULT_POLICY),
                "level 3 falls one short");
        // The console's facts carry OWNERS (level 4) — §19.5's trusted
        // operator channel passes every admin row.
        assertTrue(OpAdmission.hasAdminTier(new OpAdmission.PlayerFacts(4, true, true, true,
                true, true, false, false, true), DEFAULT_POLICY));
        // A level-0 node holder does NOT pass: the tier is level-only.
        assertFalse(OpAdmission.hasAdminTier(nodeHolderCreative(), DEFAULT_POLICY),
                "nodes never carry the admin tier");
    }
}
