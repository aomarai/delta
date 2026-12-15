package com.aomarai.delta.server;

import com.aomarai.delta.DeltaConfig;
import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.network.C2SOpRequest;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.network.S2COpRejected;
import com.aomarai.delta.server.OpAdmission.Input;
import com.aomarai.delta.server.OpAdmission.Limits;
import com.aomarai.delta.server.OpAdmission.PermissionSettings;
import com.aomarai.delta.server.OpAdmission.PlayerFacts;
import com.aomarai.delta.server.OpAdmission.Rejection;
import com.aomarai.delta.server.OpAdmission.WorldFacts;
import java.util.Optional;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Server-side handler for {@link C2SOpRequest} (§20.5, #44).
 *
 * <p>Thin pipeline around the pure {@link OpAdmission} decision: gather
 * facts (identity from the connection, never from the packet — §hard rule
 * 4), consume a rate-limit token, decide, then either audit-log + reject
 * with a typed code (§22.6, §25.3) or hand the admitted request to
 * {@link OpPipeline}, which plans synchronously and submits a budgeted
 * multi-tick job (#47) that applies and completes the op across server
 * ticks (§4.1, §4.3, §21.11).
 *
 * <p>Everything the decision needs is gathered BEFORE any reply or job
 * slot: bounds, permissions and world geometry are checked before
 * allocation or queueing (§hard rule 4), and the rejection wire payload
 * carries the typed code only — player-facing keys derive from it
 * client-side (§22.7, §6.1 CL-10 protocol v3).
 */
public final class OpRequestHandler {

    /**
     * M2 has no claim system: nothing is protected until M8 lands the
     * claim adapters behind this seam (§19.4). Admission already consumes
     * the answer, so swapping the provider is a one-line change.
     */
    private static final ProtectionProvider PROTECTION = ProtectionProvider.ALLOW_ALL;

    private OpRequestHandler() {}

    public static void handle(C2SOpRequest payload, IPayloadContext context) {
        Player sender = context.player();
        if (!(sender instanceof ServerPlayer player)) {
            // §hard rule 4: identity comes from the connection, never from
            // the packet. A server-bound op request on a non-player
            // connection is a wiring bug or an attack — drop it; there is
            // no player to correlate a rejection to.
            DeltaMod.LOGGER.warn("Delta op request on non-player connection: {}",
                    sender.getName().getString());
            return;
        }

        PermissionSettings policy = permissionsFromConfig();
        // §19.5 per-tool gate key (§19.4 editor.tool.<key> nodes): the op
        // type maps to its tool here so ONE fact pass carries the grant
        // this request actually exercises.
        String toolKey = ServerOperations.toolKeyOf(payload.operationTypeId());
        PlayerFacts playerFacts = playerFacts(player, toolKey);
        WorldFacts worldFacts = worldFacts(player.level(), payload.selection(), player);
        Integer registeredSchemaVersion =
                ServerOperations.REGISTRY.schemaVersionOf(payload.operationTypeId());
        // The token is consumed on arrival regardless of the outcome
        // (§26.1): a flooding client cannot bank idle time for a later
        // burst. Single-writer on the main thread; clock passed in (§21.9).
        boolean rateLimited = !RequestRateLimiter.instance().tryConsume(
                player.getUUID(), System.nanoTime());
        int inFlightJobs = JobTracker.INSTANCE.inFlight(player.getUUID());
        int activeJobs = OpScheduler.activeCount();
        Limits limits = limitsFromConfig();

        Input input = new Input(
                payload.malformed(),
                payload.protocolVersion(),
                payload.operationTypeId(),
                payload.operationSchemaVersion(),
                registeredSchemaVersion,
                payload.selection(),
                payload.parameters().length,
                inFlightJobs,
                activeJobs,
                rateLimited,
                playerFacts,
                worldFacts,
                limits,
                policy);
        Optional<Rejection> rejection = OpAdmission.decide(input);
        if (rejection.isPresent()) {
            reject(player, context, payload, input, rejection.get());
            return;
        }

        // Accepted — audit the request (§25.3), then hand it to the pipeline,
        // which plans synchronously and submits a budgeted multi-tick job
        // (#47). The job owns the job slot (acquired at submission, released
        // on completion or failure), so the in-flight cap sees real
        // occupancy across ticks (§4.1). Deferred replies go through
        // PacketDistributor on the player connection — context::reply is
        // only valid during this handler call and must never be captured
        // across the job's lifetime.
        OpAudit.accepted("", player.getUUID().toString(), player.getName().getString(),
                payload.requestId(), payload,
                // §25.3 "Flags: Bypass used": which bypasses this request
                // exercised — granted AND the condition that check would
                // have refused was true.
                OpAudit.bypassUsed(playerFacts, policy, payload.selection(), worldFacts,
                        limits));
        OpPipeline.execute(player.level(), payload, deferredReply(player), player.getUUID(),
                PolicySubject.ofPlayer(player),
                // Plan-time warnings (#126, §22.7): key-only chat over the
                // player's connection — never concatenated text.
                (key, argument) -> player.sendSystemMessage(
                        Component.translatable(key, argument)));
    }

    /**
     * Reply channel that stays valid across the job's lifetime: sends each
     * payload to the player via {@link PacketDistributor}. Never throws — a
     * huge job can outlive the session, and a failed send (disconnect) must
     * not fail the job or leak its job slot.
     */
    private static Consumer<CustomPacketPayload> deferredReply(ServerPlayer player) {
        return payload -> {
            try {
                PacketDistributor.sendToPlayer(player, payload);
            } catch (RuntimeException e) {
                DeltaMod.LOGGER.debug("Dropped Delta reply (connection closed)", e);
            }
        };
    }

    /**
     * Builds admission limits from server config at request time (§26.1).
     * Config is loaded by the time a request arrives; values are read here
     * rather than cached so file edits take effect on the next request
     * (#47: limits adjustable without a code change).
     */
    static Limits limitsFromConfig() {
        return new Limits(
                DeltaConfig.MAX_SELECTION_BLOCKS.getAsInt(),
                DeltaConfig.MAX_PARAMETER_BYTES.getAsInt(),
                DeltaConfig.MAX_JOBS_PER_PLAYER.getAsInt(),
                DeltaConfig.MAX_ACTIVE_JOBS.getAsInt());
    }

    /**
     * Builds the §19.4 permission settings from server config at request
     * time (#144, §26.1 + the admin-level extension): the same use-time
     * pattern as {@link #limitsFromConfig} — file edits change enforcement
     * on the next request without a restart (#47).
     */
    static PermissionSettings permissionsFromConfig() {
        return new PermissionSettings(
                DeltaConfig.OPERATOR_LEVEL.getAsInt(),
                DeltaConfig.REQUIRE_CREATIVE.get(),
                DeltaConfig.ADMIN_LEVEL.getAsInt());
    }

    // --- fact gathering (the only MC-facing part of the pipeline) ---

    /**
     * The §19.4 fact gathering SHARED BY BOTH CHANNELS (#144): the network
     * handler and every command gate resolve through this one helper, so
     * atoms and the level convention can never drift between channels.
     * Node flags are the RAW explicit grants ({@link EditorNodes} atoms);
     * the §19.4 resolution (node, then operator/admin-level default, then
     * deny) happens in the pure {@link OpAdmission} gates.
     *
     * <p>{@code toolKey} is the editor tool key (§19.5) the request
     * exercises — null when it is not tool-gated (status, undo), in which
     * case {@code hasEditorToolNode} is false. Gamemode matrix (§19.4):
     * only creative passes the creative gate; survival, adventure and
     * spectator are survival-equivalent (the node, or
     * {@code require_creative=false}).
     */
    static PlayerFacts playerFacts(ServerPlayer player, String toolKey) {
        PermissionSet permissions = player.permissions();
        return new PlayerFacts(
                EditorNodes.levelOf(permissions),
                EditorNodes.has(permissions, EditorNodes.USE),
                EditorNodes.has(permissions, EditorNodes.SURVIVAL),
                EditorNodes.has(permissions, EditorNodes.HISTORY_UNDO),
                EditorNodes.has(permissions, EditorNodes.HISTORY_OTHERS),
                toolKey != null && EditorNodes.has(permissions, EditorNodes.toolAtom(toolKey)),
                EditorNodes.has(permissions, EditorNodes.BYPASS_LIMITS),
                EditorNodes.has(permissions, EditorNodes.BYPASS_REGIONS),
                player.gameMode() == GameType.CREATIVE);
    }

    /**
     * World geometry facts for a selection. {@code player} is null for the
     * console (§19.5: all commands work from the server console): claim
     * providers are player-scoped (§19.4, M8), so console selections are
     * never region-protected here — the M2 provider answers false anyway.
     */
    static WorldFacts worldFacts(ServerLevel level, Selection selection, ServerPlayer player) {
        DimensionType dimension = level.dimensionType();
        int minBuildHeight = dimension.minY();
        // maxBuildHeight is EXCLUSIVE: the overworld spans [-64, 320), i.e.
        // minY + logicalHeight (384) = 320 is the first invalid y (§21.2).
        int maxBuildHeight = minBuildHeight + dimension.logicalHeight();
        // Inclusive block bounds → exclusive AABB bounds (+1 per axis).
        AABB box = new AABB(
                (double) selection.minX(), (double) selection.minY(), (double) selection.minZ(),
                (double) selection.maxX() + 1.0, (double) selection.maxY() + 1.0,
                (double) selection.maxZ() + 1.0);
        boolean withinWorldBorder = level.getWorldBorder().isWithinBounds(box);
        boolean regionProtected = player != null
                && PROTECTION.isRegionProtected(player, level, selection);
        return new WorldFacts(minBuildHeight, maxBuildHeight, withinWorldBorder, regionProtected);
    }

    // --- audit trail (§25.3) ---

    private static void reject(ServerPlayer player, IPayloadContext context,
            C2SOpRequest payload, Input input, Rejection rejection) {
        // Every rejection is logged with actor, request and the typed code
        // BEFORE the client is told anything; the log carries the detail
        // the player-facing keys must not (§22.7).
        OpAudit.rejected("", player.getUUID().toString(), player.getName().getString(),
                payload.requestId(), input, rejection);
        // §26.4 rejection metric (#68): the admission funnel counts here,
        // the post-acceptance funnel counts in OpPipeline.reject.
        TickMetrics.INSTANCE.recordRejection(rejection.code());
        // Protocol v3 (§6.1 CL-10): the wire carries the typed code only;
        // the player-facing keys derive from it client-side (§22.7).
        context.reply(new S2COpRejected(DeltaProtocol.PROTOCOL_VERSION, payload.requestId(),
                rejection.code()));
    }
}
