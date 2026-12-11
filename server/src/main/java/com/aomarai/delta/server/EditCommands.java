package com.aomarai.delta.server;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.FillParameters;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.network.C2SOpRequest;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.network.S2COpAccepted;
import com.aomarai.delta.network.S2COpCompleted;
import com.aomarai.delta.network.S2COpRejected;
import com.aomarai.delta.network.S2CProgress;
import com.aomarai.delta.server.OpAdmission.Input;
import com.aomarai.delta.server.OpAdmission.Limits;
import com.aomarai.delta.server.OpAdmission.PlayerFacts;
import com.aomarai.delta.server.OpAdmission.Rejection;
import com.aomarai.delta.server.OpAdmission.WorldFacts;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.blocks.BlockInput;
import net.minecraft.commands.arguments.blocks.BlockStateArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * Operator commands (§19.5): the server-side, client-mod-free surface —
 * {@code /edit fill}, {@code /edit status}, {@code /edit cancel} and
 * {@code /edit undo} — registered on the server so players without the
 * client mod and the server console can use the permitted ones.
 * Every command works from the console, with audit entries attributed to
 * the console (§19.5, §25.3) — except {@code undo}: the console has no
 * own history to undo, so it is refused (CL-1, #61 review).
 *
 * <p>Single decision convention: the command path funnels through the SAME
 * pure {@link OpAdmission} decision and the SAME stateless {@link OpPipeline}
 * as the network path (#44, #45) — one audit trail, typed rejections (§22.6),
 * no second implementation to drift. Players pay the same rate token and job
 * slot as network requests (§26.1); the console is the trusted operator
 * channel: full permission, no rate limiting, no job slot, and no region
 * protection (claim providers are player-scoped, §19.4/M8).
 *
 * <p>Command names follow the design's literal {@code /edit} root; the §19.5
 * table marks them placeholders. {@code /edit fill} uses vanilla {@code /fill}
 * corner syntax, normalized (min/max per axis) because {@link Selection}
 * rejects inverted corners. Per-tool permission nodes ({@code editor.tool.*})
 * land with the M8 permission system; until then the fill command uses the
 * {@code editor.use} admission gate.
 */
@EventBusSubscriber(modid = DeltaMod.MODID)
public final class EditCommands {

    /**
     * Facts for the trusted operator channel: owners-level permission (passes
     * every gate), creative (passes the mutation creative gate), no rate
     * limiting and no job slot — the console cannot exhaust a player quota
     * (§19.5). Region protection stays false: claim providers are
     * player-scoped (§19.4) and {@link ProtectionProvider#ALLOW_ALL} answers
     * false anyway.
     */
    private static final PlayerFacts CONSOLE_FACTS =
            new PlayerFacts(PermissionLevel.OWNERS.id(), true, true, true, true, false, false);

    /** Stateless single-tick apply pipeline (#45); the command path's own instance. */
    private static final OpPipeline PIPELINE = new OpPipeline();

    /** Correlation id for command-issued ops (§25.3); never reused, never zero. */
    private static final AtomicLong NEXT_REQUEST_ID = new AtomicLong();

    private EditCommands() {}

    /**
     * {@link RegisterCommandsEvent} is posted to the game bus and
     * {@code @EventBusSubscriber} routes non-{@code IModBusEvent} events
     * there, so the plain subscription receives it.
     */
    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        register(event.getDispatcher(), event.getBuildContext());
    }

    /**
     * The command tree (§19.5): {@code /edit fill|status|cancel|undo}. The
     * surface grows per milestone — fill/status/cancel (M2), undo (M3,
     * #61); the redo, admin and dry-run rows of the §19.5 table land with
     * later milestones and the permission system.
     */
    static void register(CommandDispatcher<CommandSourceStack> dispatcher,
            CommandBuildContext context) {
        dispatcher.register(Commands.literal("edit")
                .then(Commands.literal("fill")
                        .then(Commands.argument("from", BlockPosArgument.blockPos())
                                .then(Commands.argument("to", BlockPosArgument.blockPos())
                                        .then(Commands.argument("target",
                                                        BlockStateArgument.block(context))
                                                .executes(ctx -> fill(ctx,
                                            BlockPosArgument.getBlockPos(ctx, "from"),
                                            BlockPosArgument.getBlockPos(ctx, "to"),
                                            ctx.getArgument("target", BlockInput.class)
                                                    .getState()))))))
                .then(Commands.literal("status").executes(EditCommands::status))
                .then(Commands.literal("cancel")
                        .executes(ctx -> cancel(ctx, null))
                        .then(Commands.argument("job", IntegerArgumentType.integer())
                                .executes(ctx -> cancel(ctx,
                                        IntegerArgumentType.getInteger(ctx, "job")))))
                .then(Commands.literal("undo")
                        .executes(ctx -> undo(ctx, 1))
                        .then(Commands.argument("count", IntegerArgumentType.integer(1))
                                .executes(ctx -> undo(ctx,
                                        IntegerArgumentType.getInteger(ctx, "count"))))));
    }

    /**
     * {@code /edit fill <from> <to> <target>}: build the selection and the
     * exact target descriptor, then the shared admission decision (#44) and
     * single-tick pipeline (#45). Corners are normalized (min/max per axis) —
     * vanilla {@code /fill} requires ordered corners and {@link Selection}
     * rejects inverted ones, so normalizing keeps the command forgiving
     * without a second failure mode (§22.6).
     */
    private static int fill(CommandContext<CommandSourceStack> ctx, BlockPos from, BlockPos to,
            BlockState target) {
        CommandSourceStack source = ctx.getSource();
        try {
            int minX = Math.min(from.getX(), to.getX());
            int minY = Math.min(from.getY(), to.getY());
            int minZ = Math.min(from.getZ(), to.getZ());
            int maxX = Math.max(from.getX(), to.getX());
            int maxY = Math.max(from.getY(), to.getY());
            int maxZ = Math.max(from.getZ(), to.getZ());
            Selection selection = Selection.box(minX, minY, minZ, maxX, maxY, maxZ);
            byte[] parameters =
                    FillParameters.of(BlockStateResolver.descriptorOf(target)).toBytes();
            ServerPlayer player = playerOf(source);
            PlayerFacts playerFacts =
                    player != null ? OpRequestHandler.playerFacts(player) : CONSOLE_FACTS;
            WorldFacts worldFacts =
                    OpRequestHandler.worldFacts(source.getLevel(), selection, player);
            int inFlightJobs =
                    player != null ? JobTracker.INSTANCE.inFlight(player.getUUID()) : 0;
            int activeJobs = OpScheduler.activeCount();
            // The token is consumed on arrival regardless of the outcome
            // (§26.1); the console is exempt — the trusted operator channel
            // (§19.5). Single-writer on the main thread; clock passed in.
            boolean rateLimited = player != null
                    && !RequestRateLimiter.instance().tryConsume(
                            player.getUUID(), System.nanoTime());
            long requestId = NEXT_REQUEST_ID.incrementAndGet();
            Limits limits = OpRequestHandler.limitsFromConfig();
            Input input = new Input(false, DeltaProtocol.PROTOCOL_VERSION,
                    FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                    ServerOperations.REGISTRY.schemaVersionOf(FillOperation.TYPE_ID),
                    selection, parameters.length, inFlightJobs, activeJobs, rateLimited,
                    playerFacts, worldFacts, limits);
            Optional<Rejection> rejection = OpAdmission.decide(input);
            if (rejection.isPresent()) {
                logRejected(source, requestId, input, rejection.get());
                feedback(source, rejection.get());
                return 0;
            }
            C2SOpRequest request = new C2SOpRequest(DeltaProtocol.PROTOCOL_VERSION, requestId,
                    FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION, selection, parameters,
                    0L, 0, selection.volumeUpperBound());
            logAccepted(source, request);
            runPipeline(source, player, request);
            return 1;
        } catch (DeltaException e) {
            // Build-phase failure (corner caps, descriptor caps, unknown
            // block): typed codes only (§22.6), logged, never swallowed.
            DeltaMod.LOGGER.warn("Delta command build failure (command): code={} reason={}",
                    e.code(), e.getMessage());
            feedback(source, new Rejection(e.code(), DeltaMessages.messageKey(e.code()),
                    DeltaMessages.hintKey(e.code())));
            return 0;
        }
    }

    /**
     * {@code /edit status} (§19.5): own queue depth and limits. Query gate:
     * {@code editor.use} only — the creative gate applies to mutations, not
     * reads, so this uses {@link OpAdmission#hasEditorUse}.
     */
    private static int status(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = queryDenial(source);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        ServerPlayer player = playerOf(source);
        int inFlight = player != null ? JobTracker.INSTANCE.inFlight(player.getUUID()) : 0;
        source.sendSuccess(() -> Component.translatable("delta.command.status.queue", inFlight),
                false);
        source.sendSuccess(() -> Component.translatable("delta.command.status.limits",
                OpAdmission.MAX_SELECTION_BLOCKS, OpAdmission.MAX_PARAMETER_BYTES,
                OpAdmission.MAX_JOBS_PER_PLAYER), false);
        return 1;
    }

    /**
     * {@code /edit cancel [job]} (§19.5): M2 ops are single-tick, so nothing
     * is cancellable yet — the job id is parsed, audited and ignored; the
     * scheduler (#47, M4) gives it meaning.
     */
    private static int cancel(CommandContext<CommandSourceStack> ctx, Integer job) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = queryDenial(source);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        // Cancellation is an administrative action: always audited (§25.3).
        DeltaMod.LOGGER.info("Delta job cancel requested (command): actor={} jobId={} "
                + "outcome=not-implemented", source.getTextName(), job);
        source.sendSuccess(() -> Component.translatable("delta.command.cancel.noop"), false);
        return 1;
    }

    /**
     * {@code /edit undo [n]} (§19.5, #61): undo n entries from the actor's
     * own history, newest first — an n larger than the available history
     * undoes what exists. The §8.3 conflict pre-check runs against the
     * current world BEFORE anything is consumed, so a mismatch refuses the
     * whole batch with the typed {@code E_CONFLICT} (§22.6) and the
     * history stays intact; entries are recorded per dimension, and an
     * entry from another dimension refuses the same way (CL-6). §8.3's
     * interactive choices (partial / force / cancel) are client-side UX —
     * the M3 server refuses with the typed code and its existing hint.
     * Each submitted entry is removed from history as its inverse is
     * accepted, so a mid-batch rejection leaves the remaining entries in
     * place; a job that fails mid-apply re-records its entry best-effort
     * ({@link OpJob}). Undoed entries leave the history; the forward patch
     * is retained for a later redo, out of M3 scope. Each entry goes
     * through the same budgeted pipeline as any edit (§8.1), newest first —
     * the scheduler's FIFO preserves that order.
     */
    private static int undo(CommandContext<CommandSourceStack> ctx, int n) {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = playerOf(source);
        if (player == null) {
            // No own history exists for the console, and undoing over
            // other players is M8 admin tooling (§19.4, editor.history.others).
            logUndoRejected(source, n, ErrorCode.E_NOT_PERMITTED, null);
            feedback(source, notPermitted());
            return 0;
        }
        UUID owner = player.getUUID();
        // One rate token per invocation, consumed on arrival regardless of
        // the outcome (§26.1 — the fill command's semantics: OpRequestHandler
        // consumes before decide()'s gates too); the E_QUOTA feedback still
        // waits for the busy checks (decide()'s order: permissions before
        // resource caps).
        boolean rateLimited = !RequestRateLimiter.instance().tryConsume(owner, System.nanoTime());
        PlayerFacts facts = OpRequestHandler.playerFacts(player);
        if (!OpAdmission.hasHistoryUndo(facts)) {
            logUndoRejected(source, n, ErrorCode.E_NOT_PERMITTED, null);
            feedback(source, notPermitted());
            return 0;
        }
        Level level = source.getLevel();
        List<HistoryStore.Entry> entries = HistoryStore.INSTANCE.newest(owner, n);
        if (entries.isEmpty()) {
            DeltaMod.LOGGER.info("Delta undo refused (command): actor={} ({}) requested={} "
                    + "reason=empty-history", actorId(source), source.getTextName(), n);
            source.sendFailure(Component.translatable("delta.command.undo.empty"));
            return 0;
        }
        // Busy caps BEFORE the conflict scan (#61 review): decide()'s order
        // is permission, then resource caps, then the plan work — a
        // refused batch never pays for the scan. JobTracker.acquire is
        // uncapped (admission enforces), so both caps are checked here:
        // the per-player cap and the global active-job cap the fill path
        // enforces through decide().
        Limits limits = OpRequestHandler.limitsFromConfig();
        if (JobTracker.INSTANCE.inFlight(owner) + entries.size() > limits.maxJobsPerPlayer()) {
            logUndoRejected(source, n, ErrorCode.E_BUSY, "per-player");
            feedback(source, new Rejection(ErrorCode.E_BUSY,
                    DeltaMessages.messageKey(ErrorCode.E_BUSY),
                    DeltaMessages.hintKey(ErrorCode.E_BUSY)));
            return 0;
        }
        if (OpScheduler.activeCount() + entries.size() > limits.maxActiveJobs()) {
            logUndoRejected(source, n, ErrorCode.E_BUSY, "global");
            feedback(source, new Rejection(ErrorCode.E_BUSY,
                    DeltaMessages.messageKey(ErrorCode.E_BUSY),
                    DeltaMessages.hintKey(ErrorCode.E_BUSY)));
            return 0;
        }
        if (rateLimited) {
            logUndoRejected(source, n, ErrorCode.E_QUOTA, null);
            feedback(source, new Rejection(ErrorCode.E_QUOTA,
                    DeltaMessages.messageKey(ErrorCode.E_QUOTA),
                    DeltaMessages.hintKey(ErrorCode.E_QUOTA)));
            return 0;
        }
        // §8.3: every entry must still match the world — and be in this
        // dimension — before ANY of them is consumed: the refusal is
        // atomic and the history stays intact. The check is pure over a
        // position→descriptor adapter plus a per-section chunk-presence
        // probe; an unverifiable section refuses rather than reads vacuous
        // air (CL-6).
        String dimension = level.dimension().identifier().toString();
        UndoConflictCheck.DescriptorAt current = currentDescriptorAt(level);
        for (HistoryStore.Entry entry : entries) {
            if (!entry.dimension().equals(dimension)) {
                // The fingerprints describe another world (#61 review):
                // §8.3's "undo anyway" is client-side UX over the typed code.
                logUndoRejected(source, n, ErrorCode.E_CONFLICT, "dimension=" + entry.dimension());
                feedback(source, new Rejection(ErrorCode.E_CONFLICT,
                        DeltaMessages.messageKey(ErrorCode.E_CONFLICT),
                        DeltaMessages.hintKey(ErrorCode.E_CONFLICT)));
                return 0;
            }
            Optional<InverseCapture.SectionFingerprint> mismatch =
                    UndoConflictCheck.firstMismatch(entry.capture(), current);
            if (mismatch.isPresent()) {
                InverseCapture.SectionFingerprint section = mismatch.get();
                logUndoRejected(source, n, ErrorCode.E_CONFLICT,
                        "[" + section.sectionX() + ", " + section.sectionY()
                                + ", " + section.sectionZ() + "]");
                feedback(source, new Rejection(ErrorCode.E_CONFLICT,
                        DeltaMessages.messageKey(ErrorCode.E_CONFLICT),
                        DeltaMessages.hintKey(ErrorCode.E_CONFLICT)));
                return 0;
            }
        }
        // Submit newest-first; each entry is removed from history as its
        // inverse is accepted, so a mid-batch rejection leaves the
        // remaining entries in place (CL-6).
        Consumer<CustomPacketPayload> reply =
                payload -> feedbackPayload(source, payload, "delta.command.undo.");
        int submitted = 0;
        List<Long> requestIds = new ArrayList<>(entries.size());
        for (HistoryStore.Entry entry : entries) {
            long requestId = NEXT_REQUEST_ID.incrementAndGet();
            InverseCapture capture = entry.capture();
            if (PIPELINE.executePatch(level, capture, entry.dimension(), reply, owner,
                    requestId)) {
                HistoryStore.INSTANCE.remove(owner, capture.requestId());
                requestIds.add(requestId);
                submitted++;
            }
        }
        if (submitted == 0) {
            // Every entry was rejected by the pipeline (e.g. an
            // unresolvable descriptor after a mod removal) — the typed
            // rejections already replied; nothing was consumed.
            DeltaMod.LOGGER.info("Delta undo not submitted (command): actor={} ({}) "
                    + "requested={} reason=pipeline-rejected", actorId(source),
                    source.getTextName(), n);
            return 0;
        }
        DeltaMod.LOGGER.info("Delta undo submitted (command): actor={} ({}) entries={} "
                + "requestIds={}", actorId(source), source.getTextName(), submitted, requestIds);
        final int announced = submitted;
        source.sendSuccess(() -> Component.translatable("delta.command.undo.starting", announced),
                false);
        return 1;
    }

    /**
     * The production §8.3 world seam (#61): descriptors via the canonical
     * resolver with a per-invocation cache keyed by canonical state
     * identity — a selection-cap scan resolves each distinct state once
     * (AGENTS.md inner-loop budget) — and chunk presence per section.
     */
    private static UndoConflictCheck.DescriptorAt currentDescriptorAt(Level level) {
        return new UndoConflictCheck.DescriptorAt() {
            private final HashMap<BlockState, BlockDescriptor> cache = new HashMap<>();

            @Override
            public BlockDescriptor descriptorAt(BlockPos pos) {
                BlockState state = level.getBlockState(pos);
                BlockDescriptor cached = cache.get(state);
                if (cached == null) {
                    cached = BlockStateResolver.descriptorOf(state);
                    cache.put(state, cached);
                }
                return cached;
            }

            @Override
            public boolean isSectionLoaded(int sectionX, int sectionZ) {
                // Section x,z are chunk x,z (16 blocks per chunk column).
                return level.getChunkSource().getChunkNow(sectionX, sectionZ) != null;
            }
        };
    }

    /** The typed E_NOT_PERMITTED rejection (§22.6 catalog + §22.7 keys). */
    private static Rejection notPermitted() {
        return new Rejection(ErrorCode.E_NOT_PERMITTED,
                DeltaMessages.messageKey(ErrorCode.E_NOT_PERMITTED),
                DeltaMessages.hintKey(ErrorCode.E_NOT_PERMITTED));
    }

    /**
     * Undo refusal audit (§25.3), mirroring the op-rejection lines; the
     * detail names the cause — the conflicting section for a §8.3
     * mismatch, the recorded dimension for a cross-dimension refusal, the
     * cap that rejected a busy batch, or "-" (review round 1).
     */
    private static void logUndoRejected(CommandSourceStack source, int requested,
            ErrorCode code, String detail) {
        DeltaMod.LOGGER.warn("Delta undo rejected (command): actor={} ({}) requested={} code={} "
                        + "detail={}",
                actorId(source), source.getTextName(), requested, code,
                detail == null ? "-" : detail);
    }

    /** The query gate ({@code editor.use} or operator level), or null when granted. */
    private static Rejection queryDenial(CommandSourceStack source) {
        ServerPlayer player = playerOf(source);
        PlayerFacts facts = player != null ? OpRequestHandler.playerFacts(player) : CONSOLE_FACTS;
        if (OpAdmission.hasEditorUse(facts)) {
            return null;
        }
        return new Rejection(ErrorCode.E_NOT_PERMITTED,
                DeltaMessages.messageKey(ErrorCode.E_NOT_PERMITTED),
                DeltaMessages.hintKey(ErrorCode.E_NOT_PERMITTED));
    }

    /** Typed rejection feedback: message key plus optional hint (§22.7). */
    private static void feedback(CommandSourceStack source, Rejection rejection) {
        // §26.4 rejection metric (#68): every typed refusal on the command
        // channel funnels through here, so the by-code totals cover them
        // too (#72 review). The network channel counts at its own funnels
        // (OpPipeline.reject, OpRequestHandler.reject); a rejection is
        // counted exactly once — the channels never both see one.
        TickMetrics.INSTANCE.recordRejection(rejection.code());
        source.sendFailure(Component.translatable(rejection.userMessageKey()));
        if (rejection.hintKey() != null) {
            source.sendFailure(Component.translatable(rejection.hintKey()));
        }
    }

    /**
     * Maps pipeline replies into command feedback (§22.7 keys only). The
     * payload types are shared across commands; {@code keyPrefix} selects
     * the per-command wording ({@code delta.command.fill.} vs
     * {@code delta.command.undo.}, #61).
     */
    private static void feedbackPayload(CommandSourceStack source, CustomPacketPayload reply,
            String keyPrefix) {
        if (reply instanceof S2COpAccepted accepted) {
            source.sendSuccess(() -> Component.translatable(keyPrefix + "accepted",
                    accepted.estimatedCostBlocks()), false);
        } else if (reply instanceof S2CProgress progress) {
            source.sendSuccess(() -> Component.translatable(keyPrefix + "progress",
                    progress.blocksDone(), progress.blocksTotal()), false);
        } else if (reply instanceof S2COpCompleted completed) {
            source.sendSuccess(() -> Component.translatable(keyPrefix + "completed",
                    completed.blocksChanged(), completed.elapsedMillis()), false);
        } else if (reply instanceof S2COpRejected rejected) {
            source.sendFailure(Component.translatable(rejected.userMessage()));
            rejected.hint().ifPresent(hint -> source.sendFailure(Component.translatable(hint)));
        }
    }

    /**
     * Runs the pipeline for players (§4.1). The pipeline plans
     * synchronously and submits a budgeted multi-tick job (#47). The job
     * owns the job slot (acquired at submission, released on completion or
     * failure), so there is no per-call slot management here.
     */
    private static void runPipeline(CommandSourceStack source, ServerPlayer player,
            C2SOpRequest request) {
        Consumer<CustomPacketPayload> reply =
                payload -> feedbackPayload(source, payload, "delta.command.fill.");
        if (player == null) {
            // Console: no job slot and no rate token — the trusted operator
            // channel (§19.5).
            PIPELINE.execute(source.getLevel(), request, reply, null);
            return;
        }
        PIPELINE.execute(source.getLevel(), request, reply, player.getUUID());
    }

    /** The acting player, or null for the console (§19.5). */
    private static ServerPlayer playerOf(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer player ? player : null;
    }

    // --- audit trail (§25.3), mirrors OpRequestHandler with "(command)" suffix ---

    private static void logRejected(CommandSourceStack source, long requestId, Input input,
            Rejection rejection) {
        DeltaMod.LOGGER.warn(
                "Delta op rejected (command): actor={} ({}) requestId={} code={} malformed={} "
                        + "protocolVersion={} (server={}) typeId={} schemaVersion={} "
                        + "registeredSchemaVersion={} selection=[{}, {}, {} -> {}, {}, {}] "
                        + "parameterBytes={} inFlight={} rateLimited={}",
                actorId(source), source.getTextName(), requestId, rejection.code(),
                input.malformed(), input.protocolVersion(), DeltaProtocol.PROTOCOL_VERSION,
                input.operationTypeId(), input.operationSchemaVersion(),
                input.registeredSchemaVersion(), input.selection().minX(), input.selection().minY(),
                input.selection().minZ(), input.selection().maxX(), input.selection().maxY(),
                input.selection().maxZ(), input.parameterBytes(), input.inFlightJobs(),
                input.rateLimited());
    }

    private static void logAccepted(CommandSourceStack source, C2SOpRequest request) {
        Selection selection = request.selection();
        DeltaMod.LOGGER.info(
                "Delta op request accepted (command): player={} typeId={} schemaVersion={} "
                        + "flags={} selection=[{}, {}, {} -> {}, {}, {}] parameters={}B seed={} "
                        + "declaredEstimate={}",
                source.getTextName(), request.operationTypeId(), request.operationSchemaVersion(),
                request.flags(), selection.minX(), selection.minY(), selection.minZ(),
                selection.maxX(), selection.maxY(), selection.maxZ(), request.parameters().length,
                request.seed(), request.declaredSizeEstimate());
    }

    /** Audit actor id (§25.3): the player uuid, or "console" for the server console. */
    private static String actorId(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer player
                ? player.getUUID().toString()
                : "console";
    }
}
