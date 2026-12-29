package com.aomarai.delta.server;

import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.LimitDefaults;
import com.aomarai.delta.core.PermissionDecision;
import com.aomarai.delta.core.PermissionNode;
import com.aomarai.delta.core.PermissionSet;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.network.DeltaProtocol;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The pure admission decision (§20.5, §22.6): given the facts about a
 * decoded request, the player and the world, decide whether the server
 * accepts it — and if not, which typed code to reject with. No Minecraft
 * types, no world access, no allocation beyond the decision itself: the
 * handler gathers facts, this decides, the handler replies (§hard rule 4 —
 * bounds and permissions are checked BEFORE any job is allocated or
 * queued).
 *
 * <p>Check order is deliberate (§22.6): malformed input first (nothing
 * about it is trustworthy), then protocol/schema identity, then the size
 * caps (before any work), then world geometry, then protection, then
 * permissions, and finally the resource caps (in-flight jobs, rate). A
 * request that fails several checks is reported with the earliest one, so
 * the client sees the most fundamental problem first.
 *
 * <p>Limits are named constants with § citations (§26.1 config seeds the
 * values in #47). Permission resolution follows §19.4 (#144): explicit
 * node grants ({@link EditorNodes} atoms) resolve first, then the
 * operator/admin-level defaults carried by {@link PermissionSettings},
 * then deny — vanilla's boolean-only {@code PermissionSet} has no
 * explicit-deny surface, so "absence" IS the fall-through to the level
 * default. The {@code bypassLimits}/{@code bypassRegions} hooks (§19.4
 * node table) resolve through the same order now, and the audit layer
 * records which bypasses a request exercised (§25.3).
 */
public final class OpAdmission {

    /**
     * The §19.4 permission settings admission resolves nodes against
     * (#144, §26.1) — gathered from {@code delta-common.toml} at use time
     * (the #47 pattern; {@code OpRequestHandler.permissionsFromConfig})
     * and passed in so this class stays Minecraft-free and unit-testable.
     * Ids are {@code PermissionLevel.id()}: 0=ALL, 1=MODERATORS,
     * 2=GAMEMASTERS, 3=ADMINS, 4=OWNERS (javap-verified against 1.21.11).
     * Defaults match §26.1 (operator level 1 = Moderate, require-creative
     * true) plus the §19.4 admin-level extension (4 = OWNERS; PR decision
     * note — §26.1 names no admin-level knob).
     */
    public record PermissionSettings(int operatorLevelId, boolean requireCreative,
            int adminLevelId) {}

    /**
     * Maximum selection volume in blocks — mirrors core's construction-time
     * cap (Selection.MAX_SELECTION_VOLUME, 2^28 ≈ 268M): a generous
     * overflow/abuse guard, NOT a practical size limit (#47 supersedes the
     * old §20.12 "a few million" 4M value — tens-of-millions-of-blocks
     * schematics must paste). Defense in depth against a selection that
     * slipped past the codec; the config seam for #47 (§26.1 {@code
     * limits.max_selection_blocks}).
     */
    public static final long MAX_SELECTION_BLOCKS = LimitDefaults.MAX_SELECTION_BLOCKS;

    /**
     * Maximum parameter bytes, re-checked at admission (§hard rule 4).
     * Matches the wire cap {@link DeltaProtocol#MAX_C2S_PAYLOAD_BYTES} so
     * the codec and the admission layer can never disagree.
     */
    public static final int MAX_PARAMETER_BYTES = DeltaProtocol.MAX_C2S_PAYLOAD_BYTES;

    /**
     * Maximum concurrent jobs per player (§26.1 {@code limits.max_jobs_per_player}
     * = 4, §20.12 "queued jobs ~4").
     */
    public static final int MAX_JOBS_PER_PLAYER = LimitDefaults.MAX_JOBS_PER_PLAYER;

    /**
     * Maximum concurrent jobs server-wide — the global memory/backpressure
     * cap for queued patches (§4.6 "global memory cap for queued patches",
     * §26.1). Each active job holds a decoded patch + resolved states in
     * memory; bounding concurrency bounds the total. 16 = 4 fully-loaded
     * players at the per-player cap, with headroom for legitimate
     * multi-player use while keeping huge-paste memory bounded. Config
     * seam: §26.1 {@code limits.max_active_jobs} (#47).
     */
    public static final int MAX_ACTIVE_JOBS = LimitDefaults.MAX_ACTIVE_JOBS;

    /**
     * Permission facts about the requesting player (§19.4, §26.1, #144).
     * The level id is {@code PermissionLevel.id()} — 0 for the
     * everyone-level ({@code ALL}) and for permission sets that expose no
     * level; every node flag is the RAW explicit grant (queried through
     * {@link EditorNodes}) — the §19.4 resolution (node, then
     * operator/admin-level default, then deny) happens in the gate
     * helpers below, never at gathering. {@code hasEditorToolNode} is the
     * grant for the tool THIS request exercises (§19.5 per-tool nodes;
     * false when the request is not tool-gated, e.g. status or undo).
     * {@code creative} is the game-mode fact — only
     * {@code GameType.CREATIVE} passes the creative gate; survival,
     * adventure and spectator all map to false (survival-equivalent,
     * §19.4 gamemode matrix).
     */
    public record PlayerFacts(
            int permissionLevelId,
            boolean hasEditorUseNode,
            boolean hasEditorSurvivalNode,
            boolean hasEditorHistoryUndoNode,
            boolean hasEditorHistoryOthersNode,
            boolean hasEditorToolNode,
            boolean hasBypassLimitsNode,
            boolean hasBypassRegionsNode,
            boolean creative) {}

    /**
     * World geometry facts (§21.2): build height bounds and protection.
     * {@code maxBuildHeight} is EXCLUSIVE — the first y above the world
     * (overworld: -64 + 384 = 320).
     */
    public record WorldFacts(
            int minBuildHeight,
            int maxBuildHeight,
            boolean withinWorldBorder,
            boolean regionProtected) {}

    /** Resource caps applied to one request (§20.12, §26.1). */
    public record Limits(long maxSelectionBlocks, int maxParameterBytes, int maxJobsPerPlayer,
            int maxActiveJobs) {

        /** The M2 defaults; #47 makes these server config. */
        public static Limits defaults() {
            return new Limits(MAX_SELECTION_BLOCKS, MAX_PARAMETER_BYTES, MAX_JOBS_PER_PLAYER,
                    MAX_ACTIVE_JOBS);
        }
    }

    /**
     * Everything admission needs to decide about one request. All fields
     * are plain values gathered by the handler — no Minecraft types, so the
     * decision is deterministic and unit-testable (§21.9).
     */
    public record Input(
            boolean malformed,
            int protocolVersion,
            int operationTypeId,
            int operationSchemaVersion,
            Integer registeredSchemaVersion,
            Selection selection,
            int parameterBytes,
            int inFlightJobs,
            int activeJobs,
            boolean rateLimited,
            PlayerFacts player,
            WorldFacts world,
            Limits limits,
            PermissionSettings policy) {}

    /**
     * Why a request was refused (§22.6): the typed code alone. Player-facing
     * keys derive from it at the render sites ({@link DeltaMessages}, §22.7;
     * CL-10 protocol v3 stores nothing composed).
     */
    public record Rejection(ErrorCode code) {}

    private OpAdmission() {}

    /**
     * Decides admission. Returns the rejection, or empty when the request
     * is accepted.
     */
    public static Optional<Rejection> decide(Input input) {
        if (input.malformed()) {
            return Optional.of(reject(ErrorCode.E_MALFORMED));
        }
        if (input.protocolVersion() != DeltaProtocol.PROTOCOL_VERSION) {
            return Optional.of(reject(ErrorCode.E_VERSION));
        }
        Integer registeredSchemaVersion = input.registeredSchemaVersion();
        if (registeredSchemaVersion == null) {
            // Unknown operation type id: the server does not know this op
            // at all — treat as malformed rather than leaking a version.
            return Optional.of(reject(ErrorCode.E_MALFORMED));
        }
        if (registeredSchemaVersion.intValue() != input.operationSchemaVersion()) {
            return Optional.of(reject(ErrorCode.E_VERSION));
        }
        if (input.parameterBytes() > input.limits().maxParameterBytes()) {
            return Optional.of(reject(ErrorCode.E_TOO_LARGE));
        }
        PlayerFacts player = input.player();
        PermissionSettings policy = input.policy();
        if (!bypassLimits(player, policy)
                && input.selection().volumeUpperBound() > input.limits().maxSelectionBlocks()) {
            return Optional.of(reject(ErrorCode.E_TOO_LARGE));
        }
        WorldFacts world = input.world();
        Selection selection = input.selection();
        if (!world.withinWorldBorder()
                || selection.minY() < world.minBuildHeight()
                || selection.maxY() >= world.maxBuildHeight()) {
            return Optional.of(reject(ErrorCode.E_OUT_OF_WORLD));
        }
        if (world.regionProtected() && !bypassRegions(player, policy)) {
            return Optional.of(reject(ErrorCode.E_PROTECTED));
        }
        if (!hasMutation(player, policy)) {
            // Both the base editor permission, the per-tool gate and the
            // creative gate refuse with the same typed code (§22.6) — one
            // check, one answer.
            return Optional.of(reject(ErrorCode.E_NOT_PERMITTED));
        }
        // Global memory/backpressure cap (§4.6): bound total active jobs
        // so a flood of huge pastes cannot accumulate unbounded patch
        // memory. Server-wide, checked before the per-player cap.
        if (input.activeJobs() >= input.limits().maxActiveJobs()) {
            return Optional.of(reject(ErrorCode.E_BUSY));
        }
        if (input.inFlightJobs() >= input.limits().maxJobsPerPlayer()) {
            return Optional.of(reject(ErrorCode.E_BUSY));
        }
        if (input.rateLimited()) {
            return Optional.of(reject(ErrorCode.E_QUOTA));
        }
        return Optional.empty();
    }

    /**
     * The permission tree for one actor (#223): the raw node grants
     * become explicit allow decisions; everything else resolves
     * through the tree's default levels against the configured
     * operator/admin levels. All gate helpers below delegate here.
     */
    static PermissionSet permissionSet(PlayerFacts player, PermissionSettings policy) {
        Map<PermissionNode, PermissionDecision> explicit = new HashMap<>();
        if (player.hasEditorUseNode()) {
            explicit.put(PermissionNode.EDITOR_USE, PermissionDecision.ALLOW);
        }
        if (player.hasEditorSurvivalNode()) {
            explicit.put(PermissionNode.EDITOR_SURVIVAL, PermissionDecision.ALLOW);
        }
        if (player.hasEditorHistoryUndoNode()) {
            explicit.put(PermissionNode.EDITOR_HISTORY_UNDO, PermissionDecision.ALLOW);
        }
        if (player.hasEditorHistoryOthersNode()) {
            explicit.put(PermissionNode.EDITOR_HISTORY_OTHERS, PermissionDecision.ALLOW);
        }
        if (player.hasEditorToolNode()) {
            explicit.put(PermissionNode.TOOL, PermissionDecision.ALLOW);
        }
        if (player.hasBypassLimitsNode()) {
            explicit.put(PermissionNode.EDITOR_BYPASS_LIMITS, PermissionDecision.ALLOW);
        }
        if (player.hasBypassRegionsNode()) {
            explicit.put(PermissionNode.EDITOR_BYPASS_REGIONS, PermissionDecision.ALLOW);
        }
        return new PermissionSet(explicit, player.permissionLevelId(),
                policy.operatorLevelId(), policy.adminLevelId());
    }

    /**
     * Whether the facts grant the base editor permission — the {@code
     * delta:editor.use} node or an operator level at or above the
     * configured {@code operator_level} (§26.1, §19.4) — WITHOUT the
     * creative gate. This is the gate read-only commands use (§19.5:
     * {@code /edit status} requires {@code editor.use} only); {@link
     * #hasMutation} adds the per-tool and creative gates for mutations.
     */
    public static boolean hasEditorUse(PlayerFacts player, PermissionSettings policy) {
        return permissionSet(player, policy).isAllowed(PermissionNode.EDITOR_USE);
    }

    /**
     * Whether the tool gate resolves for one tool (§19.4 resolution order,
     * §19.5 per-tool node): the explicit {@code delta:editor.tool.<key>}
     * node OR an operator level at or above the configured {@code
     * operator_level}. Pure (no facts record) so the permission summary
     * and the permission-change re-validation resolve per tool without
     * re-gathering facts.
     */
    public static boolean toolGranted(boolean toolNode, int permissionLevelId,
            PermissionSettings policy) {
        Map<PermissionNode, PermissionDecision> explicit = toolNode
                ? Map.of(PermissionNode.TOOL, PermissionDecision.ALLOW)
                : Map.of();
        return new PermissionSet(explicit, permissionLevelId,
                policy.operatorLevelId(), policy.adminLevelId())
                .isAllowed(PermissionNode.TOOL);
    }

    /**
     * Whether the creative gate passes (§26.1 {@code require_creative}):
     * creative players and holders of {@code delta:editor.survival} pass;
     * when the setting is false everyone passes. Survival, adventure and
     * spectator are the same fact here — {@code
     * OpRequestHandler.playerFacts} maps every non-creative game mode to
     * {@code creative=false} (§19.4 gamemode matrix; PR decision note).
     */
    public static boolean creativeGate(PlayerFacts player, PermissionSettings policy) {
        return !policy.requireCreative() || player.creative() || player.hasEditorSurvivalNode();
    }

    /**
     * Whether the facts grant world mutation — {@code editor.use} PLUS the
     * {@code editor.tool.<key>} gate for the exercised tool PLUS the
     * creative gate — exactly the triple {@link #decide} applies for
     * network ops. Command-side mutations (#135: {@code /edit fill},
     * {@code /edit cut}, {@code /edit paste}) gate through this so the two
     * channels can never drift; read-only commands use {@link
     * #hasEditorUse} or {@link #toolGranted} instead (§19.5, #144).
     */
    public static boolean hasMutation(PlayerFacts player, PermissionSettings policy) {
        return hasEditorUse(player, policy)
                && toolGranted(player.hasEditorToolNode(), player.permissionLevelId(), policy)
                && creativeGate(player, policy);
    }

    /**
     * Whether the facts grant the undo gate — the {@code
     * delta:editor.history.undo} node or an operator level of at least the
     * configured {@code operator_level} (§19.4, §19.5: default operators).
     * Undo is its own tool gate (#61): it does not reuse
     * {@link #hasEditorUse} (undoing is a mutation of the actor's OWN
     * history, not general editor use), and the creative gate does not
     * apply — the node is an explicit grant (§19.4) and operator-level
     * actors are the trusted-operator default.
     */
    public static boolean hasHistoryUndo(PlayerFacts player, PermissionSettings policy) {
        return permissionSet(player, policy).isAllowed(PermissionNode.EDITOR_HISTORY_UNDO);
    }

    /**
     * Whether the facts grant another player's history (§19.4 {@code
     * editor.history.others}, node-table default Admins): the explicit
     * node OR an admin level at or above the configured {@code admin_level}.
     * The M8-C admin tooling (#146) consumes this gate; #144 lands the
     * resolution so both channels share it.
     */
    public static boolean hasHistoryOthers(PlayerFacts player, PermissionSettings policy) {
        return permissionSet(player, policy).isAllowed(PermissionNode.EDITOR_HISTORY_OTHERS);
    }

    /**
     * Whether the facts place the actor at the admin tier for the §19.5
     * admin-only rows (#146): queue, metrics, reload and the audit query
     * are LEVEL-gated — §19.4's node table defines no node for them — so
     * the gate is "level at or above the configured {@code admin_level}".
     * The console's facts carry the owners level (§19.5 trusted-operator
     * channel) and pass; the history row does NOT use this gate (it
     * resolves through {@link #hasHistoryOthers}, the node's own row).
     */
    public static boolean hasAdminTier(PlayerFacts player, PermissionSettings policy) {
        return player.permissionLevelId() >= policy.adminLevelId();
    }

    /**
     * Whether the facts bypass the selection-volume cap (§19.4 {@code
     * editor.bypass.limits}, node-table default Admins): the explicit node
     * OR an admin level at or above the configured {@code admin_level}.
     */
    public static boolean bypassLimits(PlayerFacts player, PermissionSettings policy) {
        return permissionSet(player, policy).isAllowed(PermissionNode.EDITOR_BYPASS_LIMITS);
    }

    /**
     * Whether the facts bypass the region-protection refusal (§19.4
     * {@code editor.bypass.regions}, node-table default Admins): the
     * explicit node OR an admin level at or above the configured {@code
     * admin_level}. The §19.4 hook that used to "stay false until the
     * permission system lands" resolves through the same order as every
     * other grant now (#144).
     */
    public static boolean bypassRegions(PlayerFacts player, PermissionSettings policy) {
        return permissionSet(player, policy).isAllowed(PermissionNode.EDITOR_BYPASS_REGIONS);
    }

    private static Rejection reject(ErrorCode code) {
        return new Rejection(code);
    }
}
