package com.aomarai.delta.server;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.SectionDelta;
import com.aomarai.delta.network.C2SEditEstimate;
import com.aomarai.delta.network.C2SOpRequest;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.network.S2CEditEstimate;
import com.aomarai.delta.network.S2COpRejected;
import com.aomarai.delta.server.OpAdmission.Limits;
import com.aomarai.delta.server.OpAdmission.PermissionSettings;
import com.aomarai.delta.server.OpAdmission.PlayerFacts;
import com.aomarai.delta.server.OpAdmission.WorldFacts;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Server-side handler for {@link C2SEditEstimate} (#152 UI4, §31.14):
 * the confirm dialog's stats come from the SERVER's plan, never the
 * client's guess (§22.1). The handler mirrors {@link OpRequestHandler}'s
 * shape — identity from the connection, never the packet (§hard rule 4) —
 * with the read-surface gates: {@code editor.use} only, no tool gate and
 * no creative gate, the way {@code /edit status} resolves (§19.5; the
 * {@code OpAdmission.hasEditorUse} seam). An estimate submits no job,
 * holds no job slot and writes nothing, so it takes no §25.3 audit line
 * (the audit trail covers edits and admin actions, §25.3) — rejections
 * are debug-logged with the typed code.
 *
 * <p>Gate order mirrors admission, minus the job-slot caps: malformed →
 * protocol → schema registry → editor permission → parameter bytes →
 * selection size → world bounds → region claim → rate token. The rate
 * token is consumed on arrival REGARDLESS of the outcome (§26.1, the
 * {@link OpRequestHandler} pattern): planning is not free — the plan
 * phase costs what a real submit's costs — and a flooding client cannot
 * bank idle time for a later burst. The world-side stats (chunk columns
 * to load, block entities in loaded columns) are gathered AFTER the plan
 * succeeds; the ETA rides {@link TickMetrics}' measured throughput, or
 * the {@link S2CEditEstimate#ETA_UNKNOWN} sentinel when no edit time has
 * been recorded yet — "measure, do not guess" (AGENTS.md).
 *
 * <p>Server thread only (§hard rule 3): registered
 * {@code executesOn(MAIN)} like every Delta payload handler.
 */
public final class EditEstimateHandler {

    private EditEstimateHandler() {}

    public static void handle(C2SEditEstimate payload, IPayloadContext context) {
        Player sender = context.player();
        if (!(sender instanceof ServerPlayer player)) {
            // §hard rule 4: identity comes from the connection, never from
            // the packet. An estimate on a non-player connection is a
            // wiring bug or an attack — drop it; there is no player to
            // correlate a rejection to.
            DeltaMod.LOGGER.warn("Delta edit estimate on non-player connection: {}",
                    sender.getName().getString());
            return;
        }
        if (payload.malformed()) {
            reject(player, payload.requestId(), ErrorCode.E_MALFORMED);
            return;
        }
        if (payload.protocolVersion() != DeltaProtocol.PROTOCOL_VERSION) {
            reject(player, payload.requestId(), ErrorCode.E_VERSION);
            return;
        }
        Integer registeredSchemaVersion =
                ServerOperations.REGISTRY.schemaVersionOf(payload.operationTypeId());
        if (registeredSchemaVersion == null) {
            // Unknown op type: the server does not know this op — malformed,
            // the admission shape (OpAdmission.decide).
            reject(player, payload.requestId(), ErrorCode.E_MALFORMED);
            return;
        }
        if (registeredSchemaVersion.intValue() != payload.operationSchemaVersion()) {
            reject(player, payload.requestId(), ErrorCode.E_VERSION);
            return;
        }
        // The token is consumed on arrival regardless of the outcome
        // (§26.1): the plan phase is real work even though nothing is
        // submitted. Single-writer on the main thread; clock passed in.
        boolean rateLimited = !RequestRateLimiter.instance().tryConsume(
                player.getUUID(), System.nanoTime());

        PlayerFacts playerFacts = OpRequestHandler.playerFacts(player, null);
        PermissionSettings policy = OpRequestHandler.permissionsFromConfig();
        Limits limits = OpRequestHandler.limitsFromConfig();
        // §19.5 read-surface gate: editor.use only — the status/cancel
        // precedent (OpAdmission.hasEditorUse), NOT the mutation gate.
        if (!OpAdmission.hasEditorUse(playerFacts, policy)) {
            reject(player, payload.requestId(), ErrorCode.E_NOT_PERMITTED);
            return;
        }
        if (payload.parameters().length > limits.maxParameterBytes()) {
            reject(player, payload.requestId(), ErrorCode.E_TOO_LARGE);
            return;
        }
        if (!OpAdmission.bypassLimits(playerFacts, policy)
                && payload.selection().volumeUpperBound() > limits.maxSelectionBlocks()) {
            reject(player, payload.requestId(), ErrorCode.E_TOO_LARGE);
            return;
        }
        WorldFacts worldFacts =
                OpRequestHandler.worldFacts(player.level(), payload.selection(), player);
        if (!worldFacts.withinWorldBorder()
                || payload.selection().minY() < worldFacts.minBuildHeight()
                || payload.selection().maxY() >= worldFacts.maxBuildHeight()) {
            reject(player, payload.requestId(), ErrorCode.E_OUT_OF_WORLD);
            return;
        }
        if (worldFacts.regionProtected()
                && !OpAdmission.bypassRegions(playerFacts, policy)) {
            reject(player, payload.requestId(), ErrorCode.E_PROTECTED);
            return;
        }
        if (rateLimited) {
            reject(player, payload.requestId(), ErrorCode.E_QUOTA);
            return;
        }

        // The SAME plan enforcement point as the commit path: the
        // estimate cannot diverge from what the op would do (§31.14).
        // flags 0 + declaredSizeEstimate 0 — an estimate carries neither
        // (C2SEditEstimate has no flags field).
        C2SOpRequest asRequest = new C2SOpRequest(
                payload.protocolVersion(),
                payload.requestId(),
                payload.operationTypeId(),
                payload.operationSchemaVersion(),
                payload.selection(),
                payload.parameters(),
                payload.seed(),
                0,
                0L);
        OpPipeline.Estimate estimate;
        try {
            estimate = OpPipeline.estimate(asRequest, PolicySubject.ofPlayer(player),
                    player.level());
        } catch (DeltaException e) {
            DeltaMod.LOGGER.debug("Delta estimate rejected: requestId={} code={} reason={}",
                    payload.requestId(), e.code(), e.getMessage());
            reject(player, payload.requestId(), e.code());
            return;
        } catch (RuntimeException e) {
            DeltaMod.LOGGER.error("Delta estimate planning failure: requestId={}",
                    payload.requestId(), e);
            reject(player, payload.requestId(), ErrorCode.E_INTERNAL);
            return;
        }

        // World-side stats (§31.14): the chunk columns the patch touches
        // minus the loaded ones. Section coordinates share the >>4 shift
        // with chunk columns (both 16 blocks wide), so a section's x/z
        // ARE its chunk coordinates. Unloaded columns are counted, not
        // loaded — an estimate never forces a chunk (§hard rule: no
        // synchronous world load on the request path).
        HashSet<Long> columns = new HashSet<>();
        for (SectionDelta unit : estimate.sections()) {
            columns.add(columnKey(unit.sectionX(), unit.sectionZ()));
        }
        ServerChunkCache chunks = player.level().getChunkSource();
        int chunksToLoad = 0;
        int blockEntities = 0;
        for (long key : columns) {
            int chunkX = (int) (key >> 32);
            int chunkZ = (int) (key & 0xFFFFFFFFL);
            if (!chunks.hasChunk(chunkX, chunkZ)) {
                chunksToLoad++;
                continue;
            }
            // getChunkNow is non-forcing and nullable: a column that
            // unloaded between hasChunk and here simply contributes no
            // entities — the chunksToLoad line already covers it.
            LevelChunk chunk = chunks.getChunkNow(chunkX, chunkZ);
            if (chunk == null) {
                chunksToLoad++;
                continue;
            }
            for (BlockPos pos : chunk.getBlockEntities().keySet()) {
                if (payload.selection().contains(pos.getX(), pos.getY(), pos.getZ())) {
                    blockEntities++;
                }
            }
        }

        // Measured throughput (§26.4): the ETA projects the plan's block
        // count through the server's own edit-rate samples; with no edit
        // time recorded the sentinel lets the dialog say "measuring"
        // instead of guessing (AGENTS.md: measure, do not guess).
        double blocksPerSecond = TickMetrics.INSTANCE.blocksPerSecond();
        long etaMillis = blocksPerSecond > 0.0
                ? (long) (estimate.estimatedBlocks() * 1000.0 / blocksPerSecond)
                : S2CEditEstimate.ETA_UNKNOWN;

        List<S2CEditEstimate.EditWarning> warnings =
                new ArrayList<>(estimate.warnings().size());
        for (OpPipeline.OpWarning warning : estimate.warnings()) {
            warnings.add(new S2CEditEstimate.EditWarning(
                    warning.messageKey(), warning.argument()));
        }
        // One-shot reply over the player connection (the deferred-reply
        // shape of OpRequestHandler): a failed send (disconnected client)
        // is logged, never rethrown onto the network path.
        try {
            PacketDistributor.sendToPlayer(player, new S2CEditEstimate(
                    DeltaProtocol.PROTOCOL_VERSION,
                    payload.requestId(),
                    estimate.estimatedBlocks(),
                    estimate.sectionCount(),
                    chunksToLoad,
                    blockEntities,
                    estimate.undoSpaceBytes(),
                    etaMillis,
                    warnings));
        } catch (RuntimeException e) {
            DeltaMod.LOGGER.debug("Dropped Delta estimate reply (connection closed)", e);
        }
    }

    /**
     * Packs a chunk column into one long for the dedup set: the section
     * coordinates are ints, the pair packs into the 32+32 halves (AGENTS
     * L74: packed primitive keys, no per-tick allocation churn — the set
     * is bounded by the selection's section footprint).
     */
    private static long columnKey(int sectionX, int sectionZ) {
        return ((long) sectionX << 32) | (sectionZ & 0xFFFFFFFFL);
    }

    /**
     * The typed rejection (§22.6): the wire carries the code only, the
     * client derives the player-facing keys (§22.7). Correlated by the
     * request id — the dialog's spinner resolves into the error state.
     */
    private static void reject(ServerPlayer player, long requestId, ErrorCode code) {
        TickMetrics.INSTANCE.recordRejection(code);
        DeltaMod.LOGGER.debug("Delta estimate refused: requestId={} code={}", requestId, code);
        try {
            PacketDistributor.sendToPlayer(player, new S2COpRejected(
                    DeltaProtocol.PROTOCOL_VERSION, requestId, code));
        } catch (RuntimeException e) {
            DeltaMod.LOGGER.debug("Dropped Delta estimate rejection (connection closed)", e);
        }
    }
}
