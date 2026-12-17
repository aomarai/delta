package com.aomarai.delta.server;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.ConfigReloader;
import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.FillParameters;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.network.C2SOpRequest;
import com.aomarai.delta.network.DeltaFeedback;
import com.aomarai.delta.network.DeltaFeedbackQueue;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.network.S2COpAccepted;
import com.aomarai.delta.network.S2COpCompleted;
import com.aomarai.delta.network.S2COpRejected;
import com.aomarai.delta.network.S2CProgress;
import com.aomarai.delta.server.OpAdmission.Input;
import com.aomarai.delta.server.OpAdmission.Limits;
import com.aomarai.delta.server.OpAdmission.PermissionSettings;
import com.aomarai.delta.server.OpAdmission.PlayerFacts;
import com.aomarai.delta.server.OpAdmission.Rejection;
import com.aomarai.delta.server.OpAdmission.WorldFacts;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * Operator commands (§19.5): the server-side, client-mod-free surface —
 * {@code /edit fill}, {@code /edit status}, {@code /edit cancel},
 * {@code /edit undo}, the clipboard trio {@code /edit copy}, {@code
 * /edit cut}, {@code /edit paste} (#135), the job-control row {@code
 * /edit pause} / {@code /edit resume} (#152 UI4, §31.14) and the admin
 * row {@code /edit admin} (#146) — registered on the server so players
 * without the client mod and the server console can use the permitted ones.
 * Every command works from the console, with audit entries attributed to
 * the console (§19.5, §25.3) — except {@code undo}: the console has no
 * own history to undo, so it is refused (CL-1, #61 review); the admin
 * row reaches other players' history through
 * {@code /edit admin history <player> undo} instead.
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
 * rejects inverted corners. Per-tool permission nodes (#144, §19.4/§19.5):
 * fill gates on {@code editor.use} + {@code editor.tool.fill} + the
 * creative gate; copy on use + {@code editor.tool.copy} (no creative — a
 * copy mutates no world); cut and paste on use + their own tool nodes +
 * the creative gate.
 */
@EventBusSubscriber(modid = DeltaMod.MODID)
public final class EditCommands {

    /**
     * Facts for the trusted operator channel: owners-level permission
     * (passes every permission gate — use, per-tool, history, creative),
     * no rate limiting and no job slot — the console cannot exhaust a
     * player quota (§19.5). The bypass nodes stay false: the volume cap
     * is a memory backpressure limit (§4.6, §26.1), not a permission, and
     * the console does not exempt itself from it; region protection never
     * binds the console anyway (claim providers are player-scoped, §19.4,
     * and {@link ProtectionProvider#ALLOW_ALL} answers false).
     */
    private static final PlayerFacts CONSOLE_FACTS =
            new PlayerFacts(PermissionLevel.OWNERS.id(), true, true, true, true, true,
                    false, false, true);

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
     * The command tree (§19.5): {@code /edit fill|status|cancel|undo|copy|
     * cut|paste}, plus {@code save|load} (#137 — blueprint persistence,
     * beyond the table) and {@code /edit admin} (#146 — the operator
     * tooling row). The surface grows per milestone — fill/status/cancel
     * (M2), undo (M3, #61), copy/cut/paste (M7, #135), admin (M8, #146),
     * job control pause/resume (#152 UI4, §31.14); the redo and dry-run
     * rows of the §19.5 table stay deferred.
     *
     * <p>Positional-optionals convention: an optional argument can only
     * follow the options before it, so {@code /edit copy} takes the air
     * flag BEFORE the mask (a mask-only copy omits air). {@code /edit
     * paste} names the rotate count through a {@code rotate} literal —
     * brigadier argument nodes consume the next token by TYPE, so a bare
     * {@code rotate} keyword would be parsed as the integer itself — and
     * the mirror-axis literal follows the count. Both shapes work with
     * and without a destination: {@code paste rotate <k> [x|y|z]}
     * transforms in place around the recorded origin (reported by the
     * copy message), {@code paste <x> <y> <z> [rotate <k> [x|y|z]]}
     * pastes at a destination with the transform. Documented in the PR,
     * §22.2 P0 parameter list.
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
                .then(Commands.literal("pause")
                        .executes(ctx -> pause(ctx, null))
                        .then(Commands.argument("job", IntegerArgumentType.integer())
                                .executes(ctx -> pause(ctx,
                                        IntegerArgumentType.getInteger(ctx, "job")))))
                .then(Commands.literal("resume")
                        .executes(ctx -> resume(ctx, null))
                        .then(Commands.argument("job", IntegerArgumentType.integer())
                                .executes(ctx -> resume(ctx,
                                        IntegerArgumentType.getInteger(ctx, "job")))))
                .then(Commands.literal("undo")
                        .executes(ctx -> undo(ctx, 1))
                        .then(Commands.argument("count", IntegerArgumentType.integer(1))
                                .executes(ctx -> undo(ctx,
                                        IntegerArgumentType.getInteger(ctx, "count")))))
                .then(Commands.literal("copy")
                        .then(Commands.argument("from", BlockPosArgument.blockPos())
                                .then(Commands.argument("to", BlockPosArgument.blockPos())
                                        .executes(ctx -> copy(ctx, false, null))
                                        .then(Commands.argument("air", BoolArgumentType.bool())
                                                .executes(ctx -> copy(ctx,
                                                        BoolArgumentType.getBool(ctx, "air"), null))
                                                .then(Commands.argument("mask",
                                                                BlockStateArgument.block(context))
                                                        .executes(ctx -> copy(ctx,
                                                                BoolArgumentType.getBool(ctx, "air"),
                                                                ctx.getArgument("mask",
                                                                        BlockInput.class)))))
                                        .then(Commands.argument("mask",
                                                        BlockStateArgument.block(context))
                                                .executes(ctx -> copy(ctx, false,
                                                        ctx.getArgument("mask",
                                                                BlockInput.class)))))))
                .then(Commands.literal("cut")
                        .then(Commands.argument("from", BlockPosArgument.blockPos())
                                .then(Commands.argument("to", BlockPosArgument.blockPos())
                                        .executes(ctx -> cut(ctx, null))
                                        .then(Commands.argument("mask",
                                                        BlockStateArgument.block(context))
                                                .executes(ctx -> cut(ctx,
                                                        ctx.getArgument("mask",
                                                                BlockInput.class)))))))
                .then(Commands.literal("paste")
                        .executes(ctx -> paste(ctx, null, 0, null))
                        .then(Commands.literal("rotate")
                                .then(Commands.argument("k",
                                                IntegerArgumentType.integer(0, 3))
                                        .executes(ctx -> paste(ctx, null,
                                                IntegerArgumentType
                                                        .getInteger(ctx, "k"),
                                                null))
                                        .then(Commands.literal("x")
                                                .executes(ctx -> paste(ctx, null,
                                                        IntegerArgumentType
                                                                .getInteger(ctx, "k"),
                                                        Patch.MirrorAxis.X)))
                                        .then(Commands.literal("y")
                                                .executes(ctx -> paste(ctx, null,
                                                        IntegerArgumentType
                                                                .getInteger(ctx, "k"),
                                                        Patch.MirrorAxis.Y)))
                                        .then(Commands.literal("z")
                                                .executes(ctx -> paste(ctx, null,
                                                        IntegerArgumentType
                                                                .getInteger(ctx, "k"),
                                                        Patch.MirrorAxis.Z)))))
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                .executes(ctx -> pasteDest(ctx, 0, null))
                                                .then(Commands.literal("rotate")
                                                        .then(Commands.argument("k",
                                                                        IntegerArgumentType
                                                                                .integer(0, 3))
                                                                .executes(ctx -> pasteDest(ctx,
                                                                        IntegerArgumentType
                                                                                .getInteger(
                                                                                        ctx,
                                                                                        "k"),
                                                                        null))
                                                                .then(Commands.literal("x")
                                                                        .executes(ctx -> pasteDest(ctx,
                                                                                IntegerArgumentType
                                                                                        .getInteger(ctx,
                                                                                                "k"),
                                                                                Patch.MirrorAxis.X)))
                                                                .then(Commands.literal("y")
                                                                        .executes(ctx -> pasteDest(ctx,
                                                                                IntegerArgumentType
                                                                                        .getInteger(ctx,
                                                                                                "k"),
                                                                                Patch.MirrorAxis.Y)))
                                                                .then(Commands.literal("z")
                                                                .executes(ctx -> pasteDest(ctx,
                                                                                                IntegerArgumentType
                                                                                                        .getInteger(
                                                                                                                ctx,
                                                                                                                "k"),
                                                                                                Patch.MirrorAxis.Z)))))))))
                .then(Commands.literal("save")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(ctx -> save(ctx,
                                        StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("load")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(ctx -> load(ctx,
                                        StringArgumentType.getString(ctx, "name")))))
                // Admin rows (§19.5, #146): operator tooling — queue,
                // metrics, audit query, config reload, and the
                // inspect/undo/purge history rows (§25.4). Gates: admin
                // tier for queue/metrics/audit/reload;
                // editor.history.others for the history rows.
                .then(Commands.literal("admin")
                        .then(Commands.literal("queue").executes(EditCommands::queue))
                        .then(Commands.literal("metrics").executes(EditCommands::metrics))
                        .then(Commands.literal("audit")
                                .executes(ctx -> audit(ctx, 20))
                                .then(Commands.argument("count",
                                        IntegerArgumentType.integer(1, 500))
                                        .executes(ctx -> audit(ctx, IntegerArgumentType
                                                .getInteger(ctx, "count")))))
                        .then(Commands.literal("reload").executes(EditCommands::reload))
                        .then(Commands.literal("history")
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .executes(EditCommands::historyInspect)
                                        .then(Commands.literal("undo")
                                                .executes(ctx -> historyUndo(ctx, 1))
                                                .then(Commands.argument("count",
                                                        IntegerArgumentType.integer(1))
                                                        .executes(ctx -> historyUndo(ctx,
                                                                IntegerArgumentType.getInteger(
                                                                        ctx, "count")))))
                                        .then(Commands.literal("purge")
                                                .executes(EditCommands::historyPurge))))));
    }

    /**
     * {@code /edit save <name>} (#137, §20.7): persist the actor's
     * clipboard as a server-held blueprint. Gate: the export permission
     * (§19.5 table :1494 — the {@code editor.clipboard.export} node OR
     * operator level; the console is the trusted operator channel, §19.5).
     * The storage name is SERVER-GENERATED (§20.7 :1789-1790); the user
     * name is the catalog key. Saving an existing name overwrites it.
     */
    private static int save(CommandContext<CommandSourceStack> ctx, String name) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = exportDenial(source);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        ServerPlayer player = playerOf(source);
        String actor = actorId(source);
        Optional<ClipboardStore.Clipboard> found = ClipboardStore.INSTANCE.get(actor);
        if (found.isEmpty()) {
            DeltaMod.LOGGER.info("Delta save refused (command): actor={} ({}) "
                    + "reason=empty-clipboard", actor, source.getTextName());
            source.sendFailure(Component.translatable("delta.command.save.empty"));
            return 0;
        }
        try {
            BlueprintStore.Saved saved = BlueprintStore.INSTANCE.save(source.getServer(),
                    name, actor, found.get());
            DeltaMod.LOGGER.info("Delta blueprint saved (command): actor={} ({}) name={} "
                    + "storage={} bytes={}", actor, source.getTextName(), saved.name(),
                    saved.storage(), saved.bytes());
            source.sendSuccess(() -> Component.translatable("delta.command.save.done",
                    name, DeltaMessages.number(player, saved.bytes())), false);
            return 1;
        } catch (DeltaException e) {
            DeltaMod.LOGGER.warn("Delta command build failure (save): code={} reason={}",
                    e.code(), e.getMessage());
            feedback(source, new Rejection(e.code()));
            return 0;
        }
    }

    /**
     * {@code /edit load <name>} (#137, §20.7): replace the actor's
     * clipboard with a saved blueprint. Gate: the import permission (the
     * same atom {@code /edit}-upload uses — §19.5 table :1493; the console
     * is the trusted operator channel). The parse enforces the §20.7
     * hostile limits; the store cap decides acceptance (§21.14
     * backpressure — the previous clipboard survives a refusal).
     */
    private static int load(CommandContext<CommandSourceStack> ctx, String name) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = importDenial(source);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        ServerPlayer player = playerOf(source);
        String actor = actorId(source);
        ClipboardStore.Clipboard clip;
        try {
            clip = BlueprintStore.INSTANCE.load(source.getServer(), name);
        } catch (DeltaException e) {
            DeltaMod.LOGGER.warn("Delta command build failure (load): code={} reason={}",
                    e.code(), e.getMessage());
            feedback(source, new Rejection(e.code()));
            return 0;
        }
        if (clip == null) {
            DeltaMod.LOGGER.info("Delta load refused (command): actor={} ({}) "
                    + "reason=unknown-blueprint name={}", actor, source.getTextName(), name);
            source.sendFailure(Component.translatable("delta.command.load.unknown", name));
            return 0;
        }
        int outcome = ClipboardStore.INSTANCE.put(actor, clip);
        if (outcome != ClipboardStore.STORED) {
            logClipboardRejected(source, "load", ErrorCode.E_TOO_LARGE,
                    "bytes=" + ClipboardStore.sizeOf(clip)
                            + " cap=" + (outcome == ClipboardStore.NOT_RECORDED_OVER_CAP
                                    ? "per-player" : "global"));
            feedback(source, new Rejection(ErrorCode.E_TOO_LARGE));
            return 0;
        }
        long acc = 0L;
        for (SectionDelta section : clip.patch().sections()) {
            acc += section.countChanged();
        }
        final long cells = acc;
        DeltaMod.LOGGER.info("Delta blueprint loaded (command): actor={} ({}) name={} "
                + "blocks={} origin=[{}, {}, {}]", actor, source.getTextName(), name, cells,
                clip.originX(), clip.originY(), clip.originZ());
        source.sendSuccess(() -> Component.translatable("delta.command.load.done",
                name, DeltaMessages.number(player, cells),
                DeltaMessages.number(player, clip.originX()),
                DeltaMessages.number(player, clip.originY()),
                DeltaMessages.number(player, clip.originZ())), false);
        return 1;
    }

    /**
     * The export gate (§19.5 table :1494): {@code /edit save} — the
     * {@code editor.clipboard.export} node OR operator level; the console
     * is the trusted operator channel (§19.5), like every other command.
     */
    private static Rejection exportDenial(CommandSourceStack source) {
        ServerPlayer player = playerOf(source);
        if (player == null) {
            return null;
        }
        return ClipboardUploadHandler.canExport(player) ? null : notPermitted();
    }

    /**
     * The import gate (§19.5 table :1493): {@code /edit load} — the same
     * {@code editor.clipboard.import} atom the upload channel checks
     * (#136), so the two import surfaces can never drift.
     */
    private static Rejection importDenial(CommandSourceStack source) {
        ServerPlayer player = playerOf(source);
        if (player == null) {
            return null;
        }
        return ClipboardUploadHandler.canImport(player) ? null : notPermitted();
    }

    /**
     * {@code /edit fill <from> <to> <target>}: build the selection and the
     * exact target descriptor, then the shared admission decision (#44) and
     * single-tick pipeline (#45) — the fact pass carries the {@code
     * editor.tool.fill} grant (#144, §19.5). Corners are normalized
     * (min/max per axis) —
     * vanilla {@code /fill} requires ordered corners and {@link Selection}
     * rejects inverted ones, so normalizing keeps the command forgiving
     * without a second failure mode (§22.6).
     */
    private static int fill(CommandContext<CommandSourceStack> ctx, BlockPos from, BlockPos to,
            BlockState target) {
        CommandSourceStack source = ctx.getSource();
        try {
            Selection selection = normalizedSelection(from, to);
            byte[] parameters =
                    FillParameters.of(BlockStateResolver.descriptorOf(target)).toBytes();
            ServerPlayer player = playerOf(source);
            // §19.4/§19.5 (#144): fill is tool-gated — the fact pass
            // carries the editor.tool.fill grant alongside the base facts.
            PlayerFacts playerFacts = player != null
                    ? OpRequestHandler.playerFacts(player, EditorNodes.TOOL_FILL)
                    : CONSOLE_FACTS;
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
            PermissionSettings policy = OpRequestHandler.permissionsFromConfig();
            Input input = new Input(false, DeltaProtocol.PROTOCOL_VERSION,
                    FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                    ServerOperations.REGISTRY.schemaVersionOf(FillOperation.TYPE_ID),
                    selection, parameters.length, inFlightJobs, activeJobs, rateLimited,
                    playerFacts, worldFacts, limits, policy);
            Optional<Rejection> rejection = OpAdmission.decide(input);
            if (rejection.isPresent()) {
                OpAudit.rejected(OpAudit.COMMAND_CHANNEL, actorId(source),
                        source.getTextName(), requestId, input, rejection.get());
                feedback(source, rejection.get());
                return 0;
            }
            C2SOpRequest request = new C2SOpRequest(DeltaProtocol.PROTOCOL_VERSION, requestId,
                    FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION, selection, parameters,
                    0L, 0, selection.volumeUpperBound());
            OpAudit.accepted(OpAudit.COMMAND_CHANNEL, actorId(source), source.getTextName(),
                    requestId, request,
                    OpAudit.bypassUsed(playerFacts, policy, selection, worldFacts, limits));
            runPipeline(source, player, request);
            return 1;
        } catch (DeltaException e) {
            // Build-phase failure (corner caps, descriptor caps, unknown
            // block): typed codes only (§22.6), logged, never swallowed.
            DeltaMod.LOGGER.warn("Delta command build failure (command): code={} reason={}",
                    e.code(), e.getMessage());
            feedback(source, new Rejection(e.code()));
            return 0;
        }
    }

    /**
     * {@code /edit status} (§19.5): own queue depth and limits. Query gate:
     * {@code editor.use} only — the creative gate applies to mutations, not
     * reads, so this uses {@link OpAdmission#hasEditorUse}. The reported
     * limits are the config values admission enforces (#87) — never the
     * compile-time defaults.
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
        // The enforced limits, read at use time — the same Limits
        // admission decides with (#87), never the compile-time defaults.
        Limits limits = OpRequestHandler.limitsFromConfig();
        source.sendSuccess(() -> Component.translatable("delta.command.status.queue",
                DeltaMessages.number(player, inFlight)), false);
        source.sendSuccess(() -> Component.translatable("delta.command.status.limits",
                DeltaMessages.number(player, limits.maxSelectionBlocks()),
                DeltaMessages.number(player, limits.maxParameterBytes()),
                DeltaMessages.number(player, limits.maxJobsPerPlayer())), false);
        return 1;
    }

    /**
     * {@code /edit cancel [job]} (§19.5, §21.15, #152 UI4): cooperative
     * cancellation of a running or queued job. The job id is the request
     * id the admin queue row displays; without one, the actor's newest
     * active job. Scope (§21.15 "Owner or admin"): a player acts on
     * their own jobs only — an admin player canceling OTHERS' jobs
     * through a player command is recorded follow-up — and the console
     * (the trusted operator channel) reaches any job. The flag is
     * consumed at the job's next loop top: the current unit finishes,
     * applied work stays undoable through the partial capture (§21.15
     * "keep or roll back" — rolling back is the existing {@code /edit
     * undo}), and the job fails terminally with the typed {@link
     * ErrorCode#E_CANCELLED}, distinct from a §19.4 revocation.
     * Audited like any administrative action (§25.3); the job's own
     * terminal line carries the cancellation outcome.
     */
    private static int cancel(CommandContext<CommandSourceStack> ctx, Integer job) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = queryDenial(source);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        ServerPlayer player = playerOf(source);
        OpJob target = resolveJobControlTarget(player, job);
        if (target == null) {
            return jobControlNoJob(source);
        }
        // Cancellation is an administrative action: always audited (§25.3).
        // The terminal audit rides the job's own failTerminal line (the
        // cancelRequested flag); this line records the request itself.
        DeltaMod.LOGGER.info("Delta job cancel requested (command): actor={} jobId={} "
                + "outcome=requested", source.getTextName(), target.requestId);
        target.requestCancel(ErrorCode.E_CANCELLED);
        source.sendSuccess(() -> Component.translatable("delta.command.cancel.requested",
                DeltaMessages.number(player, target.requestId)), false);
        return 1;
    }

    /**
     * {@code /edit pause [job]} (§31.14, #152 UI4): "a pause is a
     * first-class state, not a cancel" — the job keeps its slot and chunk
     * tickets and stops consuming budget at its next loop top; {@code
     * /edit resume} (or a cancel — a cancel always wins over a pause)
     * ends it. Same scope as {@code /edit cancel}. The client's Jobs
     * panel learns the state through the {@link DeltaFeedback.OpJobControl}
     * projection; the chat line stays the server's own record.
     */
    private static int pause(CommandContext<CommandSourceStack> ctx, Integer job) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = queryDenial(source);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        ServerPlayer player = playerOf(source);
        OpJob target = resolveJobControlTarget(player, job);
        if (target == null) {
            return jobControlNoJob(source);
        }
        DeltaMod.LOGGER.info("Delta job pause requested (command): actor={} jobId={} "
                + "outcome=requested", source.getTextName(), target.requestId);
        target.requestPause();
        source.sendSuccess(() -> Component.translatable("delta.command.pause.requested",
                DeltaMessages.number(player, target.requestId)), false);
        offerFeedback(source, new DeltaFeedback.OpJobControl(target.requestId, true));
        return 1;
    }

    /**
     * {@code /edit resume [job]} (§31.14, #152 UI4): lifts a pause — the
     * job resumes at its next loop top, same cursor, same tickets. A
     * stray resume (the job is not paused) clears harmlessly.
     */
    private static int resume(CommandContext<CommandSourceStack> ctx, Integer job) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = queryDenial(source);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        ServerPlayer player = playerOf(source);
        OpJob target = resolveJobControlTarget(player, job);
        if (target == null) {
            return jobControlNoJob(source);
        }
        DeltaMod.LOGGER.info("Delta job resume requested (command): actor={} jobId={} "
                + "outcome=requested", source.getTextName(), target.requestId);
        target.requestResume();
        source.sendSuccess(() -> Component.translatable("delta.command.resume.requested",
                DeltaMessages.number(player, target.requestId)), false);
        offerFeedback(source, new DeltaFeedback.OpJobControl(target.requestId, false));
        return 1;
    }

    /**
     * Resolves the job-control target (§21.15, #152 UI4): an explicit
     * request id, or the actor's newest active job. A player only ever
     * reaches their own jobs; the console (owner null) reaches any job.
     * The int argument never approaches 2^31 within a session (per-session
     * request ids start at 1 and count up). Newest first: the no-arg form
     * targets the most recently submitted job (FIFO tail), and an explicit
     * id scan prefers the newest match. Server thread only — the
     * scheduler's list is main-thread state (§AGENTS.md hard rule 3).
     */
    private static OpJob resolveJobControlTarget(ServerPlayer player, Integer job) {
        List<OpJob> active = OpScheduler.activeJobsSnapshot();
        UUID owner = player != null ? player.getUUID() : null;
        for (int i = active.size() - 1; i >= 0; i--) {
            OpJob candidate = active.get(i);
            boolean ownerMatch = owner == null || Objects.equals(candidate.owner(), owner);
            if (ownerMatch && (job == null || candidate.requestId == job)) {
                return candidate;
            }
        }
        return null;
    }

    /** The shared "no active job matches" refusal (§22.7 key, #152 UI4). */
    private static int jobControlNoJob(CommandSourceStack source) {
        source.sendFailure(Component.translatable("delta.command.job.nojob"));
        return 0;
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
            // other players is admin tooling (§19.5, the /edit admin
            // history row — editor.history.others, #146).
            logUndoRejected(source, n, ErrorCode.E_NOT_PERMITTED, null);
            feedback(source, notPermitted());
            return 0;
        }
        return submitUndo(source, player, player.getUUID(), n, false);
    }

    /**
     * The undo submission body (#146 refactor): the actor's
     * {@code /edit undo [n]} and the admin row's {@code /edit admin
     * history <player> undo [count]} share it. The gate differs —
     * history.undo vs editor.history.others (§19.4) — and the owner is
     * the target when acting over others, the actor otherwise.
     * Everything else (rate token, busy caps, the §8.3 conflict scan,
     * per-entry submit, history removal) is identical by design: one
     * pipeline, one accounting.
     */
    private static int submitUndo(CommandSourceStack source, ServerPlayer actor, UUID owner,
            int n, boolean othersGate) {
        // One rate token per invocation, consumed on arrival regardless of
        // the outcome (§26.1 — the fill command's semantics: OpRequestHandler
        // consumes before decide()'s gates too); the E_QUOTA feedback still
        // waits for the busy checks (decide()'s order: permissions before
        // resource caps). The console actor holds no token — the trusted
        // operator channel (§19.5).
        boolean rateLimited = actor != null && !RequestRateLimiter.instance()
                .tryConsume(owner, System.nanoTime());
        // Undo is not tool-gated (#144): the fact pass carries no tool
        // key; the gate is history.undo — or history.others for the admin
        // row (node or operator level).
        PlayerFacts facts = actor != null
                ? OpRequestHandler.playerFacts(actor, null)
                : CONSOLE_FACTS;
        boolean allowed = othersGate
                ? OpAdmission.hasHistoryOthers(facts, OpRequestHandler.permissionsFromConfig())
                : OpAdmission.hasHistoryUndo(facts, OpRequestHandler.permissionsFromConfig());
        if (!allowed) {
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
            feedback(source, new Rejection(ErrorCode.E_BUSY));
            return 0;
        }
        if (OpScheduler.activeCount() + entries.size() > limits.maxActiveJobs()) {
            logUndoRejected(source, n, ErrorCode.E_BUSY, "global");
            feedback(source, new Rejection(ErrorCode.E_BUSY));
            return 0;
        }
        if (rateLimited) {
            logUndoRejected(source, n, ErrorCode.E_QUOTA, null);
            feedback(source, new Rejection(ErrorCode.E_QUOTA));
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
                feedback(source, new Rejection(ErrorCode.E_CONFLICT));
                return 0;
            }
            Optional<InverseCapture.SectionFingerprint> mismatch =
                    UndoConflictCheck.firstMismatch(entry.capture(), current);
            if (mismatch.isPresent()) {
                InverseCapture.SectionFingerprint section = mismatch.get();
                logUndoRejected(source, n, ErrorCode.E_CONFLICT,
                        "[" + section.sectionX() + ", " + section.sectionY()
                                + ", " + section.sectionZ() + "]");
                feedback(source, new Rejection(ErrorCode.E_CONFLICT));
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
            if (OpPipeline.executePatch(level, capture, entry.dimension(), reply, owner,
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
        source.sendSuccess(() -> Component.translatable("delta.command.undo.starting",
                DeltaMessages.number(actor, announced)), false);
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

    /** The typed E_NOT_PERMITTED rejection (§22.6 catalog; keys derive at render). */
    private static Rejection notPermitted() {
        return new Rejection(ErrorCode.E_NOT_PERMITTED);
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

    /**
     * {@code /edit copy <from> <to> [<air>] [<mask>]} (#135, §19.5, §22.2
     * P0): read a region into the actor's clipboard. Tool gate (#144,
     * §19.5): {@code editor.use} + {@code editor.tool.copy} — a copy
     * mutates no world, so the creative gate does not apply, the same
     * split {@code status} draws. Capture
     * failures are typed (§19.8 E_UNLOADED for absent chunks, §22.6);
     * cap failures are §21.14 backpressure — the actor's PREVIOUS
     * clipboard survives a refused copy.
     */
    private static int copy(CommandContext<CommandSourceStack> ctx, boolean includeAir,
            BlockInput mask) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = toolDenial(source, EditorNodes.TOOL_COPY);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        try {
            Selection selection = normalizedSelection(
                    BlockPosArgument.getBlockPos(ctx, "from"),
                    BlockPosArgument.getBlockPos(ctx, "to"));
            BlockDescriptor maskDesc = mask != null
                    ? BlockStateResolver.descriptorOf(mask.getState())
                    : null;
            ClipboardCapture.Capture capture = ClipboardCapture.capture(source.getLevel(),
                    selection, maskDesc, includeAir);
            if (capture.cellCount() == 0) {
                // Nothing captured: the previous clipboard stays untouched
                // (the same semantics cut gives an empty region).
                DeltaMod.LOGGER.info("Delta copy refused (command): actor={} ({}) "
                        + "reason=empty-region", actorId(source), source.getTextName());
                source.sendFailure(Component.translatable("delta.command.copy.empty"));
                offerFeedback(source, new DeltaFeedback.ClipboardEmpty("copy"));
                return 0;
            }
            ServerPlayer player = playerOf(source);
            String actor = actorId(source);
            ClipboardStore.Clipboard clipboard = new ClipboardStore.Clipboard(
                    capture.patch(), capture.originX(), capture.originY(),
                    capture.originZ(),
                    source.getLevel().dimension().identifier().toString(),
                    System.currentTimeMillis(), actor, ClipboardStore.DATA_VERSION,
                    capture.referencedMods(), capture.referencedModVersions(),
                    capture.blockEntities());
            long size = ClipboardStore.sizeOf(clipboard);
            int outcome = ClipboardStore.INSTANCE.put(actor, clipboard);
            if (outcome == ClipboardStore.STORED) {
                DeltaMod.LOGGER.info("Delta copy stored (command): actor={} ({}) blocks={} "
                        + "bytes={} origin=[{}, {}, {}]", actor, source.getTextName(),
                        capture.cellCount(), size, capture.originX(), capture.originY(),
                        capture.originZ());
                source.sendSuccess(() -> Component.translatable("delta.command.copy.done",
                        DeltaMessages.number(player, capture.cellCount()),
                        DeltaMessages.number(player, capture.originX()),
                        DeltaMessages.number(player, capture.originY()),
                        DeltaMessages.number(player, capture.originZ())), false);
                offerFeedback(source, new DeltaFeedback.ClipboardSaved("copy",
                        capture.cellCount(), capture.originX(), capture.originY(),
                        capture.originZ()));
                return 1;
            }
            // §21.14 backpressure: typed E_TOO_LARGE, previous clipboard intact.
            logClipboardRejected(source, "copy", ErrorCode.E_TOO_LARGE,
                    "bytes=" + size + " cap=" + (outcome == ClipboardStore.NOT_RECORDED_OVER_CAP
                            ? "per-player" : "global"));
            feedback(source, new Rejection(ErrorCode.E_TOO_LARGE));
            return 0;
        } catch (DeltaException e) {
            // Build-phase failure (corner caps, absent chunks, unknown
            // block): typed codes only (§22.6), logged, never swallowed.
            DeltaMod.LOGGER.warn("Delta command build failure (copy): code={} reason={}",
                    e.code(), e.getMessage());
            feedback(source, new Rejection(e.code()));
            return 0;
        }
    }

    /**
     * {@code /edit cut <from> <to> [<mask>]} (#135, §19.5, §22.2 P0):
     * copy AND remove. The clipboard entry is stored FIRST — the copy is
     * never lost — then the source is removed by an air-fill job through
     * the same policy-gated pipeline as a paste (§33.9 applies: a cut is
     * a mutation, so the mutation gate). One undo step restores the
     * source (§8.1 — the job captures the inverse); if the removal job is
     * refused (bounds, policy, caps), BOTH the stored copy and the world
     * are intact — the documented cut semantics, not a silent loss.
     * includeAir is fixed false: cutting air removes nothing.
     */
    private static int cut(CommandContext<CommandSourceStack> ctx, BlockInput mask) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = mutationDenial(source, EditorNodes.TOOL_CUT);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        try {
            Selection selection = normalizedSelection(
                    BlockPosArgument.getBlockPos(ctx, "from"),
                    BlockPosArgument.getBlockPos(ctx, "to"));
            BlockDescriptor maskDesc = mask != null
                    ? BlockStateResolver.descriptorOf(mask.getState())
                    : null;
            ClipboardCapture.Capture capture = ClipboardCapture.capture(source.getLevel(),
                    selection, maskDesc, false);
            if (capture.cellCount() == 0) {
                DeltaMod.LOGGER.info("Delta cut refused (command): actor={} ({}) "
                        + "reason=empty-region", actorId(source), source.getTextName());
                source.sendFailure(Component.translatable("delta.command.cut.empty"));
                offerFeedback(source, new DeltaFeedback.ClipboardEmpty("cut"));
                return 0;
            }
            ServerPlayer player = playerOf(source);
            String actor = actorId(source);
            ClipboardStore.Clipboard clipboard = new ClipboardStore.Clipboard(
                    capture.patch(), capture.originX(), capture.originY(),
                    capture.originZ(),
                    source.getLevel().dimension().identifier().toString(),
                    System.currentTimeMillis(), actor, ClipboardStore.DATA_VERSION,
                    capture.referencedMods(), capture.referencedModVersions(),
                    capture.blockEntities());
            long size = ClipboardStore.sizeOf(clipboard);
            int outcome = ClipboardStore.INSTANCE.put(actor, clipboard);
            if (outcome != ClipboardStore.STORED) {
                logClipboardRejected(source, "cut", ErrorCode.E_TOO_LARGE,
                        "bytes=" + size + " cap=" + (outcome == ClipboardStore.NOT_RECORDED_OVER_CAP
                                ? "per-player" : "global"));
                feedback(source, new Rejection(ErrorCode.E_TOO_LARGE));
                return 0;
            }
            DeltaMod.LOGGER.info("Delta cut stored (command): actor={} ({}) blocks={} "
                    + "bytes={} origin=[{}, {}, {}]", actor, source.getTextName(),
                    capture.cellCount(), size, capture.originX(), capture.originY(),
                    capture.originZ());
            offerFeedback(source, new DeltaFeedback.ClipboardSaved("cut",
                    capture.cellCount(), capture.originX(), capture.originY(),
                    capture.originZ()));
            // Remove the source: one air descriptor over the captured
            // positions, through the policy-gated pipeline (§33.9 gates it
            // like any forward edit; the air entry refuses only if an
            // admin denied it).
            Patch removal = ClipboardTransforms.replaceWith(capture.patch(),
                    ClipboardCapture.AIR);
            // The removal carries NO blobs: the region goes to air and the
            // undo step restores the captured contents (§8.1 — the job's
            // own inverse blobs, not the clipboard's).
            return submitPatch(source, player, removal, List.of(), "delta.command.cut.",
                    "cut", null);
        } catch (DeltaException e) {
            DeltaMod.LOGGER.warn("Delta command build failure (cut): code={} reason={}",
                    e.code(), e.getMessage());
            feedback(source, new Rejection(e.code()));
            return 0;
        }
    }

    /**
     * {@code /edit paste} — no arguments: paste at the recorded origin,
     * untransformed; {@code rotate <k> [x|y|z]} (with or without a
     * destination) transforms around the origin; {@code <x> <y> <z>
     * [rotate <k> [x|y|z]]} pastes at a destination.
     * (#135, §19.5, §22.2 P0): place the actor's clipboard. Offset,
     * rotation and mirror compose around the origin (§21.6 — {@link
     * ClipboardTransforms}),
     * then the orientation is re-tabulated (§21.6 — {@link
     * OrientationRewriter}, visible warning when modded blocks declare no
     * orientation implementation). Gates: mutation, then the decide()-order
     * world checks (volume cap, build height, world border, protection —
     * the funnel REJECTS an out-of-world paste, never clips it, §19.8),
     * busy caps and the rate token. The paste is one undo step (§8.1).
     */
    private static int paste(CommandContext<CommandSourceStack> ctx, BlockPos dest,
            int quarterTurns, Patch.MirrorAxis mirrorAxis) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = mutationDenial(source, EditorNodes.TOOL_PASTE);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        ServerPlayer player = playerOf(source);
        String actor = actorId(source);
        Optional<ClipboardStore.Clipboard> found = ClipboardStore.INSTANCE.get(actor);
        if (found.isEmpty()) {
            DeltaMod.LOGGER.info("Delta paste refused (command): actor={} ({}) "
                    + "reason=empty-clipboard", actor, source.getTextName());
            source.sendFailure(Component.translatable("delta.command.paste.empty"));
            offerFeedback(source, new DeltaFeedback.ClipboardEmpty("paste"));
            return 0;
        }
        ClipboardStore.Clipboard clip = found.get();
        try {
            // §21.6 position transform, anchored at the recorded origin.
            Patch patch = ClipboardTransforms.apply(clip.patch(),
                    clip.originX(), clip.originY(), clip.originZ(),
                    dest != null ? dest.getX() : 0, dest != null ? dest.getY() : 0,
                    dest != null ? dest.getZ() : 0, dest != null, quarterTurns,
                    mirrorAxis);
            // §4.5 paste ordering: the captured block-entity blobs ride
            // the SAME position transform (exact integers); their data
            // round-trips verbatim.
            Map<BlockPos, CompoundTag> blobs = ClipboardTransforms.applyBlockEntities(
                    clip.blockEntities(), clip.originX(), clip.originY(), clip.originZ(),
                    dest != null ? dest.getX() : 0, dest != null ? dest.getY() : 0,
                    dest != null ? dest.getZ() : 0, dest != null, quarterTurns,
                    mirrorAxis);
            // §21.6 orientation re-tabulation — only when a state
            // expectation exists (a Y mirror repositions without MC
            // orientation semantics; the states pass through).
            List<OpPipeline.OpWarning> warnings = new ArrayList<>();
            if (quarterTurns != 0 || (mirrorAxis != null && mirrorAxis != Patch.MirrorAxis.Y)) {
                OrientationRewriter.Result retabulated = OrientationRewriter.retabulate(
                        patch, quarterTurns, mirrorAxis);
                patch = retabulated.patch();
                if (!retabulated.unimplemented().isEmpty()) {
                    warnings.add(new OpPipeline.OpWarning(
                            DeltaMessages.ORIENTATION_WARNING_KEY,
                            BlockPolicyEngine.cappedIds(retabulated.unimplemented())));
                }
            }
            return submitPatch(source, player, patch, warnings, "delta.command.paste.",
                    "paste", blobs);
        } catch (DeltaException e) {
            // Typed build failure (bounds caps, a descriptor that no longer
            // resolves after mod removal): typed codes only (§22.6).
            DeltaMod.LOGGER.warn("Delta command build failure (paste): code={} reason={}",
                    e.code(), e.getMessage());
            feedback(source, new Rejection(e.code()));
            return 0;
        }
    }

    /** Reads the destination args from the context and delegates to paste. */
    private static int pasteDest(CommandContext<CommandSourceStack> ctx, int quarterTurns,
            Patch.MirrorAxis mirrorAxis) {
        return paste(ctx, new BlockPos(IntegerArgumentType.getInteger(ctx, "x"),
                IntegerArgumentType.getInteger(ctx, "y"),
                IntegerArgumentType.getInteger(ctx, "z")), quarterTurns, mirrorAxis);
    }

    /**
     * The shared command-side submission funnel for paste and for cut's
     * removal (#135): volume cap, world bounds and protection in
     * decide()'s order (§22.6) — with the §19.4 bypass hooks resolved
     * (#144: a node or admin-level holder passes the volume cap and the
     * region refusal, and the submitted audit line records which bypass
     * was exercised, §25.3) — then the busy caps and the rate token —
     * the token is consumed on arrival regardless of the outcome (§26.1,
     * the undo pattern; reported after the busy caps) and the console is
     * exempt (§19.5 trusted operator channel). The patch itself goes
     * through {@link OpPipeline#executePaste} — one enforcement point
     * with the fill path.
     *
     * @return 1 when submitted, 0 on a typed rejection (already replied)
     */
    private static int submitPatch(CommandSourceStack source, ServerPlayer player, Patch patch,
            List<OpPipeline.OpWarning> warnings, String keyPrefix, String what,
            Map<BlockPos, CompoundTag> forwardBlobs) {
        // CommandSourceStack.getLevel() is the ServerLevel (the same view the
        // fill command passes to worldFacts).
        ServerLevel level = source.getLevel();
        // Token consumed on arrival regardless of the outcome (§26.1 — the
        // fill and undo semantics); the console is exempt (§19.5). Reported
        // after the busy caps (decide()'s order: caps before rate).
        boolean rateLimited = player != null
                && !RequestRateLimiter.instance().tryConsume(player.getUUID(),
                        System.nanoTime());
        Optional<ClipboardTransforms.Bounds> bounds = ClipboardTransforms.scan(patch);
        Limits limits = OpRequestHandler.limitsFromConfig();
        // §19.4 facts (#144): the command channel resolves the same
        // gates as the network funnel — `what` is the tool key ("paste" /
        // "cut", §19.5), gathered through the shared helper.
        PlayerFacts facts = player != null
                ? OpRequestHandler.playerFacts(player, what)
                : CONSOLE_FACTS;
        PermissionSettings policy = OpRequestHandler.permissionsFromConfig();
        if (bounds.isPresent() && !OpAdmission.bypassLimits(facts, policy)
                && bounds.get().cellCount() > limits.maxSelectionBlocks()) {
            logClipboardRejected(source, what, ErrorCode.E_TOO_LARGE,
                    "cells=" + bounds.get().cellCount());
            feedback(source, new Rejection(ErrorCode.E_TOO_LARGE));
            return 0;
        }
        boolean regionProtected = false;
        if (bounds.isPresent()) {
            ClipboardTransforms.Bounds box = bounds.get();
            // The exact cell bbox; Selection.box re-validates the absolute
            // volume cap (typed E_TOO_LARGE if the transform walked the
            // patch out of the coordinate space — the callers catch it).
            Selection target = Selection.box(box.minX(), box.minY(), box.minZ(),
                    box.maxX(), box.maxY(), box.maxZ());
            WorldFacts worldFacts = OpRequestHandler.worldFacts(level, target, player);
            // §19.8: the funnel REJECTS an out-of-world paste, never clips.
            if (!worldFacts.withinWorldBorder() || target.minY() < worldFacts.minBuildHeight()
                    || target.maxY() >= worldFacts.maxBuildHeight()) {
                logClipboardRejected(source, what, ErrorCode.E_OUT_OF_WORLD,
                        "y=[" + target.minY() + ", " + target.maxY() + "]");
                feedback(source, new Rejection(ErrorCode.E_OUT_OF_WORLD));
                return 0;
            }
            regionProtected = worldFacts.regionProtected();
            if (regionProtected && !OpAdmission.bypassRegions(facts, policy)) {
                logClipboardRejected(source, what, ErrorCode.E_PROTECTED, "region");
                feedback(source, new Rejection(ErrorCode.E_PROTECTED));
                return 0;
            }
        }
        // Busy caps (§26.1) — decide() checks global before per-player.
        if (player != null) {
            UUID owner = player.getUUID();
            if (JobTracker.INSTANCE.inFlight(owner) + 1 > limits.maxJobsPerPlayer()) {
                logClipboardRejected(source, what, ErrorCode.E_BUSY, "per-player");
                feedback(source, new Rejection(ErrorCode.E_BUSY));
                return 0;
            }
            if (OpScheduler.activeCount() + 1 > limits.maxActiveJobs()) {
                logClipboardRejected(source, what, ErrorCode.E_BUSY, "global");
                feedback(source, new Rejection(ErrorCode.E_BUSY));
                return 0;
            }
        }
        if (rateLimited) {
            logClipboardRejected(source, what, ErrorCode.E_QUOTA, null);
            feedback(source, new Rejection(ErrorCode.E_QUOTA));
            return 0;
        }
        long requestId = NEXT_REQUEST_ID.incrementAndGet();
        PolicySubject subject = player != null ? PolicySubject.ofPlayer(player)
                : PolicySubject.CONSOLE;
        Consumer<CustomPacketPayload> reply =
                payload -> feedbackPayload(source, payload, keyPrefix);
        DeltaMod.LOGGER.info("Delta {} submitted (command): actor={} ({}) requestId={} "
                + "bypassUsed={}", what, actorId(source), source.getTextName(), requestId,
                OpAudit.bypassFlags(
                        OpAdmission.bypassLimits(facts, policy) && bounds.isPresent()
                                && bounds.get().cellCount() > limits.maxSelectionBlocks(),
                        OpAdmission.bypassRegions(facts, policy) && regionProtected));
        // The return code mirrors the submission outcome: a pipeline
        // rejection (denied descriptors, a stale reference) has already
        // replied through the channel — rc 0, the fill refusal's
        // precedent (nonOpFillRc=0), never a silent success.
        boolean submitted = OpPipeline.executePaste(level, patch, warnings, reply,
                player != null ? player.getUUID() : null, requestId, subject,
                (key, argument) -> source.sendSuccess(
                        () -> Component.translatable(key, argument), false), forwardBlobs,
                // §19.5 tool key (#144): the job carries it for the
                // permission re-validation.
                what);
        return submitted ? 1 : 0;
    }

    /**
     * The mutation gate for a command's tool (§19.4/§19.5/§26.1 via
     * {@link OpAdmission#hasMutation}: {@code editor.use} + the {@code
     * editor.tool.<key>} node or operator level + the creative gate;
     * #144), or null when granted.
     */
    private static Rejection mutationDenial(CommandSourceStack source, String toolKey) {
        ServerPlayer player = playerOf(source);
        PlayerFacts facts =
                player != null ? OpRequestHandler.playerFacts(player, toolKey) : CONSOLE_FACTS;
        if (OpAdmission.hasMutation(facts, OpRequestHandler.permissionsFromConfig())) {
            return null;
        }
        return notPermitted();
    }

    /**
     * The per-tool gate for a read-only tool (§19.5, #144): {@code
     * editor.use} + the {@code editor.tool.<key>} node or operator level
     * — NO creative gate (a copy mutates no world; the same split
     * {@code status} draws between reads and mutations).
     */
    private static Rejection toolDenial(CommandSourceStack source, String toolKey) {
        ServerPlayer player = playerOf(source);
        PlayerFacts facts =
                player != null ? OpRequestHandler.playerFacts(player, toolKey) : CONSOLE_FACTS;
        PermissionSettings policy = OpRequestHandler.permissionsFromConfig();
        if (OpAdmission.hasEditorUse(facts, policy)
                && OpAdmission.toolGranted(facts.hasEditorToolNode(),
                        facts.permissionLevelId(), policy)) {
            return null;
        }
        return notPermitted();
    }

    /** Clipboard-command refusal audit (§25.3), mirroring the undo rejection lines. */
    private static void logClipboardRejected(CommandSourceStack source, String command,
            ErrorCode code, String detail) {
        DeltaMod.LOGGER.warn("Delta {} rejected (command): actor={} ({}) code={} detail={}",
                command, actorId(source), source.getTextName(), code,
                detail == null ? "-" : detail);
    }

    /** Normalized box from two corners — the fill convention (Selection rejects inverted corners). */
    private static Selection normalizedSelection(BlockPos from, BlockPos to) {
        return Selection.box(
                Math.min(from.getX(), to.getX()), Math.min(from.getY(), to.getY()),
                Math.min(from.getZ(), to.getZ()), Math.max(from.getX(), to.getX()),
                Math.max(from.getY(), to.getY()), Math.max(from.getZ(), to.getZ()));
    }

    /**
     * The query gate ({@code editor.use} or operator level), or null when
     * granted. Not tool-gated (#144): status and cancel are the editor's
     * own surface — the fact pass carries no tool key.
     */
    private static Rejection queryDenial(CommandSourceStack source) {
        ServerPlayer player = playerOf(source);
        PlayerFacts facts = player != null ? OpRequestHandler.playerFacts(player, null)
                : CONSOLE_FACTS;
        if (OpAdmission.hasEditorUse(facts, OpRequestHandler.permissionsFromConfig())) {
            return null;
        }
        return new Rejection(ErrorCode.E_NOT_PERMITTED);
    }

    /** Typed rejection feedback: keys derived from the code (§22.7). */
    private static void feedback(CommandSourceStack source, Rejection rejection) {
        // §26.4 rejection metric (#68): every typed refusal on the command
        // channel funnels through here, so the by-code totals cover them
        // too (#72 review). The network channel counts at its own funnels
        // (OpPipeline.reject, OpRequestHandler.reject); a rejection is
        // counted exactly once — the channels never both see one.
        TickMetrics.INSTANCE.recordRejection(rejection.code());
        // CL-10 (v3): nothing stores composed keys — the layout derives
        // from the typed code at render time, one source (DeltaMessages).
        source.sendFailure(Component.translatable(DeltaMessages.messageKey(rejection.code())));
        String hintKey = DeltaMessages.hintKey(rejection.code());
        if (hintKey != null) {
            source.sendFailure(Component.translatable(hintKey));
        }
        offerFeedback(source, new DeltaFeedback.OpRejected(
                DeltaFeedback.COMMAND_REQUEST_ID, rejection.code()));
    }

    /**
     * Maps pipeline replies into command feedback (§22.7 keys only). The
     * payload types are shared across commands; {@code keyPrefix} selects
     * the per-command wording ({@code delta.command.fill.} vs
     * {@code delta.command.undo.}, #61). Numeric arguments are formatted
     * with the player's locale at composition time (#115).
     */
    private static void feedbackPayload(CommandSourceStack source, CustomPacketPayload reply,
            String keyPrefix) {
        ServerPlayer player = playerOf(source);
        if (reply instanceof S2COpAccepted accepted) {
            source.sendSuccess(() -> Component.translatable(keyPrefix + "accepted",
                    DeltaMessages.number(player, accepted.estimatedCostBlocks())), false);
            offerFeedback(source, new DeltaFeedback.OpAccepted(
                    accepted.requestId(), accepted.estimatedCostBlocks()));
        } else if (reply instanceof S2CProgress progress) {
            source.sendSuccess(() -> Component.translatable(keyPrefix + "progress",
                    DeltaMessages.number(player, progress.blocksDone()),
                    DeltaMessages.number(player, progress.blocksTotal())), false);
            offerFeedback(source, new DeltaFeedback.OpProgress(
                    progress.requestId(), progress.blocksDone(), progress.blocksTotal(),
                    progress.phase()));
        } else if (reply instanceof S2COpCompleted completed) {
            source.sendSuccess(() -> Component.translatable(keyPrefix + "completed",
                    DeltaMessages.number(player, completed.blocksChanged()),
                    DeltaMessages.number(player, completed.elapsedMillis())), false);
            offerFeedback(source, new DeltaFeedback.OpCompleted(
                    completed.requestId(), completed.blocksChanged(),
                    completed.elapsedMillis()));
        } else if (reply instanceof S2COpRejected rejected) {
            // Protocol v3 (§6.1 CL-10): the wire carries the typed code
            // only; the keys derive from it here at render time (§22.7) —
            // the same DeltaMessages layout the server-side Rejection
            // composes, one source, no drift.
            source.sendFailure(Component.translatable(
                    DeltaMessages.messageKey(rejected.errorCode())));
            String hintKey = DeltaMessages.hintKey(rejected.errorCode());
            if (hintKey != null) {
                source.sendFailure(Component.translatable(hintKey));
            }
            offerFeedback(source, new DeltaFeedback.OpRejected(
                    rejected.requestId(), rejected.errorCode()));
        }
    }

    /**
     * The structured UI-feedback projection (#151, §32.12): enqueue onto
     * the in-JVM bridge for the actor's client to drain. Console (no
     * entity) has no client — skipped. Chat text is never altered by this
     * bridge, so the E2E proof lines stay byte-identical.
     */
    private static void offerFeedback(CommandSourceStack source, DeltaFeedback event) {
        ServerPlayer player = playerOf(source);
        if (player != null) {
            DeltaFeedbackQueue.offer(player.getUUID(), event);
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
        // Console: no job slot and no rate token — the trusted operator
        // channel (§19.5). It holds no permission groups, so scoped
        // policy rules never bind it (§33.9) while unscoped rules do.
        PolicySubject subject = player != null ? PolicySubject.ofPlayer(player)
                : PolicySubject.CONSOLE;
        // Plan-time warnings (#126, §22.7) render through the command's
        // own source — the same key-only channel as feedback below.
        OpPipeline.execute(source.getLevel(), request, reply,
                player != null ? player.getUUID() : null, subject,
                (key, argument) -> source.sendSuccess(
                        () -> Component.translatable(key, argument), false));
    }

    /** The acting player, or null for the console (§19.5). */
    private static ServerPlayer playerOf(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer player ? player : null;
    }

    /** Audit actor id (§25.3): the player uuid, or "console" for the server console. */
    private static String actorId(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer player
                ? player.getUUID().toString()
                : "console";
    }

    /**
     * The gate shared by the admin rows (§19.5, #146): admin TIER —
     * level ≥ the configured operator level (§19.4). The §19.4 table
     * has no permission node for the admin rows themselves. The console
     * is the trusted operator channel (§19.5): its facts are OWNERS
     * level and pass every gate.
     */
    private static Rejection adminDenial(CommandSourceStack source) {
        return OpAdmission.hasAdminTier(factsOf(source), OpRequestHandler.permissionsFromConfig())
                ? null
                : new Rejection(ErrorCode.E_NOT_PERMITTED);
    }

    /** The history rows' gate: the editor.history.others node OR admin level (§19.4). */
    private static Rejection historyDenial(CommandSourceStack source) {
        return OpAdmission.hasHistoryOthers(factsOf(source),
                OpRequestHandler.permissionsFromConfig())
                ? null
                : new Rejection(ErrorCode.E_NOT_PERMITTED);
    }

    /** The acting player's facts, or the console facts for a source without an entity. */
    private static PlayerFacts factsOf(CommandSourceStack source) {
        ServerPlayer player = playerOf(source);
        return player != null ? OpRequestHandler.playerFacts(player, null) : CONSOLE_FACTS;
    }

    /**
     * The admin {@code <player>} token → UUID (§19.5 row): a UUID
     * literal first, then the server's name cache — the same resolver
     * path {@code GameProfileArgument} uses, without its UUID gap. Null
     * when neither matches; the caller answers the unknown_player key.
     */
    private static UUID resolveTarget(CommandSourceStack source, String token) {
        try {
            return UUID.fromString(token);
        } catch (IllegalArgumentException ignored) {
            // Not a UUID literal — fall through to the name cache.
        }
        return source.getServer().services().nameToIdCache().get(token)
                .map(NameAndId::id)
                .orElse(null);
    }

    /** The owner's display name when the server's name cache knows it, else the UUID. */
    private static String ownerDisplayName(CommandSourceStack source, UUID owner) {
        return source.getServer().services().nameToIdCache().get(owner)
                .map(NameAndId::name)
                .orElse(owner.toString());
    }

    // ---- admin rows (§19.5, #146) ----

    /**
     * {@code /edit admin queue}: the jobs in flight, oldest first
     * (§19.5). Read-only — not audited (a query is not an action).
     */
    private static int queue(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = adminDenial(source);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        List<OpJob> jobs = OpScheduler.activeJobsSnapshot();
        if (jobs.isEmpty()) {
            source.sendSuccess(() -> Component.translatable("delta.command.admin.queue.empty"),
                    false);
            return 1;
        }
        ServerPlayer viewer = playerOf(source);
        for (OpJob job : jobs) {
            String ownerName = job.owner() == null ? "-"
                    : ownerDisplayName(source, job.owner());
            String tool = job.toolKey() == null ? "-" : job.toolKey();
            long done = job.blocksDone;
            long total = job.blocksTotal();
            source.sendSuccess(() -> Component.translatable("delta.command.admin.queue.entry",
                    job.requestId, ownerName, DeltaMessages.number(viewer, done),
                    DeltaMessages.number(viewer, total), tool), false);
        }
        return 1;
    }

    /**
     * {@code /edit admin metrics}: the telemetry snapshot (§25.3's
     * metrics surface — #47's counters). Read-only — not audited.
     */
    private static int metrics(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = adminDenial(source);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        ServerPlayer viewer = playerOf(source);
        TickMetrics metrics = TickMetrics.INSTANCE;
        source.sendSuccess(() -> Component.translatable("delta.command.admin.metrics.throughput",
                DeltaMessages.number(viewer, (long) metrics.blocksPerSecond()),
                DeltaMessages.number(viewer, metrics.totalBlocksApplied())), false);
        source.sendSuccess(() -> Component.translatable("delta.command.admin.metrics.tick",
                DeltaMessages.number(viewer, (long) metrics.tickWithEditP50Ms()),
                DeltaMessages.number(viewer, (long) metrics.tickWithEditP95Ms()),
                DeltaMessages.number(viewer, (long) metrics.tickWithEditMaxMs())), false);
        source.sendSuccess(() -> Component.translatable("delta.command.admin.metrics.idle",
                DeltaMessages.number(viewer, (long) metrics.tickIdleP50Ms()),
                DeltaMessages.number(viewer, (long) metrics.tickIdleP95Ms()),
                DeltaMessages.number(viewer, (long) metrics.tickIdleMaxMs())), false);
        source.sendSuccess(() -> Component.translatable("delta.command.admin.metrics.edit",
                DeltaMessages.number(viewer, (long) metrics.editWorkP50Ms()),
                DeltaMessages.number(viewer, (long) metrics.editWorkP95Ms()),
                DeltaMessages.number(viewer, (long) metrics.editWorkMaxMs())), false);
        source.sendSuccess(() -> Component.translatable("delta.command.admin.metrics.queue",
                DeltaMessages.number(viewer, metrics.queueDepth()),
                DeltaMessages.number(viewer, (long) metrics.oldestJobAgeMs())), false);
        for (ErrorCode code : ErrorCode.values()) {
            long rejections = metrics.rejections(code);
            if (rejections > 0) {
                String name = code.name();
                source.sendSuccess(() -> Component.translatable(
                                "delta.command.admin.metrics.rejections", name,
                                DeltaMessages.number(viewer, rejections)), false);
            }
        }
        return 1;
    }

    /**
     * {@code /edit admin audit [count]}: the queryable audit ring
     * (§25.3's "queryable by an admin command"). Read-only — not audited.
     */
    private static int audit(CommandContext<CommandSourceStack> ctx, int count) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = adminDenial(source);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        List<String> records = AuditLog.INSTANCE.recent(count);
        if (records.isEmpty()) {
            source.sendSuccess(() -> Component.translatable("delta.command.admin.audit.empty"),
                    false);
            return 1;
        }
        for (String record : records) {
            source.sendSuccess(() -> Component.translatable("delta.command.admin.audit.entry",
                    record), false);
        }
        return 1;
    }

    /**
     * {@code /edit admin reload}: re-read the Delta config file from
     * disk without a restart. Audited — a config reload is a
     * state-changing admin action (§25.3). A malformed file fails at
     * parse BEFORE any spec mutation ({@link ConfigReloader}): the
     * running config stands.
     */
    private static int reload(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = adminDenial(source);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        Path file = FMLPaths.CONFIGDIR.get().resolve(DeltaMod.DELTA_COMMON_CONFIG_FILE);
        try {
            ConfigReloader.reload(DeltaMod.COMMON_MOD_CONFIG, file);
        } catch (RuntimeException e) {
            DeltaMod.LOGGER.warn("Delta config reload failed: {}", file, e);
            OpAudit.admin(actorId(source), source.getTextName(), "admin.reload", "failed");
            feedback(source, new Rejection(ErrorCode.E_INTERNAL));
            return 0;
        }
        OpAudit.admin(actorId(source), source.getTextName(), "admin.reload", "completed");
        source.sendSuccess(() -> Component.translatable("delta.command.admin.reload.done"),
                false);
        return 1;
    }

    /**
     * {@code /edit admin history <player>}: inspect a player's history
     * (§19.5 row; gate editor.history.others or admin level). Read-only
     * — not audited.
     */
    private static int historyInspect(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = historyDenial(source);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        String token = StringArgumentType.getString(ctx, "player");
        UUID target = resolveTarget(source, token);
        if (target == null) {
            source.sendFailure(Component.translatable("delta.command.admin.unknown_player",
                    token));
            return 0;
        }
        List<HistoryStore.Entry> entries = HistoryStore.INSTANCE.entries(target);
        if (entries.isEmpty()) {
            source.sendFailure(Component.translatable("delta.command.admin.history.empty",
                    target.toString()));
            return 1;
        }
        long bytes = 0L;
        for (HistoryStore.Entry entry : entries) {
            bytes += entry.sizeBytes();
        }
        final long totalBytes = bytes;
        final int count = entries.size();
        ServerPlayer viewer = playerOf(source);
        source.sendSuccess(() -> Component.translatable("delta.command.admin.history.entry",
                target.toString(), DeltaMessages.number(viewer, count),
                DeltaMessages.number(viewer, totalBytes)), false);
        return 1;
    }

    /**
     * {@code /edit admin history <player> undo [count]}: submit the
     * target's newest history entries as undo jobs through the shared
     * {@link #submitUndo} body. Audited on submission — acting over
     * another player's history is a state-changing admin action.
     */
    private static int historyUndo(CommandContext<CommandSourceStack> ctx, int n) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = historyDenial(source);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        String token = StringArgumentType.getString(ctx, "player");
        UUID target = resolveTarget(source, token);
        if (target == null) {
            source.sendFailure(Component.translatable("delta.command.admin.unknown_player",
                    token));
            return 0;
        }
        int rc = submitUndo(source, playerOf(source), target, n, true);
        if (rc > 0) {
            OpAudit.admin(actorId(source), source.getTextName(),
                    "admin.history.undo", "submitted:" + target);
        }
        return rc;
    }

    /**
     * {@code /edit admin history <player> purge} (§25.4): the target's
     * history AND audit records removed in one action — the audit half
     * rewrites the queryable ring and every rotated file (§25.3).
     * Audited.
     */
    private static int historyPurge(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        Rejection denial = historyDenial(source);
        if (denial != null) {
            feedback(source, denial);
            return 0;
        }
        String token = StringArgumentType.getString(ctx, "player");
        UUID target = resolveTarget(source, token);
        if (target == null) {
            source.sendFailure(Component.translatable("delta.command.admin.unknown_player",
                    token));
            return 0;
        }
        int history = HistoryStore.INSTANCE.removeAll(target);
        int audit = AuditLog.INSTANCE.purge(target.toString());
        OpAudit.admin(actorId(source), source.getTextName(), "admin.history.purge",
                "completed:" + target + ":history=" + history + ":audit=" + audit);
        ServerPlayer viewer = playerOf(source);
        source.sendSuccess(() -> Component.translatable("delta.command.admin.purge.done",
                DeltaMessages.number(viewer, history), DeltaMessages.number(viewer, audit),
                target.toString()), false);
        return 1;
    }
}
