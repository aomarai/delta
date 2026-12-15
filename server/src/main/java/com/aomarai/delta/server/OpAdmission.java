package com.aomarai.delta.server;

import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.LimitDefaults;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.network.DeltaProtocol;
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
 * values in #47); {@code bypassLimits}/{@code bypassRegions} are the hook
 * for the claim/permission system (M8, §19.4) and stay {@code false} until
 * it lands.
 */
public final class OpAdmission {

    /**
     * Operator level at or above which the editor is permitted without a
     * permission node (§26.1 {@code permissions.operator_level} = Moderate
     * = {@code PermissionLevel.MODERATORS}, whose id is 1). Hardcoded so
     * this class stays Minecraft-free and unit-testable (§20.5); the value
     * must match {@code PermissionLevel.MODERATORS.id()}.
     */
    public static final int DEFAULT_OPERATOR_LEVEL = 1;

    /**
     * Whether survival players need the editor node (§26.1
     * {@code permissions.require_creative} = true): creative players and
     * holders of {@code delta:editor.survival} pass; plain survival needs
     * an op level of at least {@link #DEFAULT_OPERATOR_LEVEL} plus the
     * survival node when this is true.
     */
    public static final boolean REQUIRE_CREATIVE = true;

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
     * Permission facts about the requesting player (§19.4, §26.1). The
     * level id is {@code PermissionLevel.id()} — 0 for the everyone-level
     * ({@code ALL}) and for permission sets that expose no level; the
     * editor nodes are mod-scoped permission atoms.
     */
    public record PlayerFacts(
            int permissionLevelId,
            boolean hasEditorUseNode,
            boolean hasEditorSurvivalNode,
            boolean hasEditorHistoryUndoNode,
            boolean creative,
            boolean bypassLimits,
            boolean bypassRegions) {}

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
            Limits limits) {}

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
        if (!input.player().bypassLimits()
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
        if (world.regionProtected() && !input.player().bypassRegions()) {
            return Optional.of(reject(ErrorCode.E_PROTECTED));
        }
        PlayerFacts player = input.player();
        if (!hasMutation(player)) {
            // Both the base editor permission and the creative gate refuse
            // with the same typed code (§22.6) — one check, one answer.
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
     * Whether the facts grant the base editor permission — the
     * {@code delta:editor.use} node or an operator level of at least
     * {@link #DEFAULT_OPERATOR_LEVEL} — WITHOUT the creative gate. This is
     * the gate read-only commands use (§19.5: {@code /edit status} requires
     * {@code editor.use} only); {@link #decide} applies it plus the
     * creative gate for mutations.
     */
    public static boolean hasEditorUse(PlayerFacts player) {
        return player.hasEditorUseNode()
                || player.permissionLevelId() >= DEFAULT_OPERATOR_LEVEL;
    }

    /**
     * Whether the facts grant world mutation — the {@code editor.use}
     * permission PLUS the creative gate — exactly the pair {@link #decide}
     * applies for network ops. Command-side mutations (#135: {@code /edit
     * cut}, {@code /edit paste}) gate through this so the two channels can
     * never drift; read-only commands use {@link #hasEditorUse} instead
     * (§19.5). Per-tool {@code editor.tool.*} nodes land with M8 (§19.4);
     * until then both channels share these atoms (the fill command's
     * precedent).
     */
    public static boolean hasMutation(PlayerFacts player) {
        return hasEditorUse(player)
                && (!REQUIRE_CREATIVE || player.creative() || player.hasEditorSurvivalNode());
    }

    /**
     * Whether the facts grant the undo gate — the {@code
     * delta:editor.history.undo} node or an operator level of at least
     * {@link #DEFAULT_OPERATOR_LEVEL} (§19.4, §19.5: default operators).
     * Undo is its own tool gate (#61): it does not reuse
     * {@link #hasEditorUse} (undoing is a mutation of the actor's OWN
     * history, not general editor use), and the creative gate does not
     * apply — the node is an explicit grant (§19.4) and operator-level
     * actors are the trusted-operator default.
     */
    public static boolean hasHistoryUndo(PlayerFacts player) {
        return player.hasEditorHistoryUndoNode()
                || player.permissionLevelId() >= DEFAULT_OPERATOR_LEVEL;
    }

    private static Rejection reject(ErrorCode code) {
        return new Rejection(code);
    }
}
