package com.aomarai.delta.client.preview;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.DeltaClientConfig;
import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.Selection;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;
import java.util.function.BiPredicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;

/**
 * The preview overlay (§5.1 "overlay pass", §5.2 Level 3, §12 M5
 * "outline first"): draws the selection bounding-box outline through the
 * game's own gizmo system ({@link Gizmos} — zero custom buffer code;
 * the per-frame gizmo collection IS the overlay batch) plus a
 * changed/unknown count readout on the HUD. The ghost mesh pipeline
 * (#106, §5.2): diff/cull on the client thread ({@link GhostDiff}),
 * per-section meshes on the mesh worker ({@link GhostMeshEngine}),
 * drawn after translucent blocks through the debug quad pipeline
 * ({@link GhostRenderer}) under the §26.2 config budgets.
 *
 * <p>Invalidation (§5.2 step 5) is event-driven: client-side chunk
 * load/unload marks the session dirty; parameters and selection change
 * through {@link PreviewSession#setOperation}; nothing rebuilds per
 * tick. The dirty flag coalesces multiple invalidations into at most
 * one recompute per frame. Session state is per-world: a level change
 * (dimension transfer, reconnect) or logout clears it.
 *
 * <p>Dev-only demo: with {@code DELTA_DEV_PREVIEW} set, a deterministic
 * 16×4×16 stone box centered on the player seeds on the first render
 * opportunity — the same env-gated pattern as the server dev harnesses.
 * Gizmos/hotbar/keybinding UI (§5.5) is out of scope for this slice.
 */
@EventBusSubscriber(modid = DeltaMod.MODID, value = Dist.CLIENT)
public final class PreviewOverlay {

    /** Outline tint (§5.4 v1: single color tint — light cyan-blue). */
    static final int OUTLINE_COLOR = 0xFF38B6FF;

    /**
     * Lang key for the HUD readout (§22.7: resolved client-side). The entry
     * lives in the client module's lang file (#108) — lang ships with
     * {@code :client}, the module that renders it.
     */
    static final String READOUT_KEY = "delta.preview.readout";

    /** Dev-gate environment variable (server dev-harness pattern). */
    static final String DEV_PREVIEW_ENV = "DELTA_DEV_PREVIEW";

    /** Read once at class init — the gate is fixed for the session. */
    private static final boolean DEV_PREVIEW_ENABLED =
            System.getenv(DEV_PREVIEW_ENV) != null;

    /** Client-thread-only session (§hard rule 3); owned by this handler. */
    private static PreviewSession session = new PreviewSession();

    /** Last frame's level: session state is per-world, cleared on change. */
    private static ClientLevel lastLevel;

    /** The dev demo seeds once per level — a rejected demo must not re-seed. */
    private static boolean demoSeeded;

    /** Mesh worker handoff (§5.2 steps 3–4): the client thread submits
     * immutable face snapshots, the render thread polls results; the
     * worker never touches live game state (§hard rule 3). */
    private static final GhostMeshEngine meshEngine = new GhostMeshEngine(DeltaMod.LOGGER);

    /** Render-thread per-section mesh cache (§5.2 step 4; §5.4 budget). */
    private static final GhostMeshCache meshCache = new GhostMeshCache();

    /**
     * Generation of the newest submitted mesh job. Polled batches carry
     * theirs ({@link GhostMeshEngine.MeshBatch}); a mismatch means a
     * superseded job's stale geometry — dropped, never installed.
     */
    private static long lastMeshGeneration = -1L;

    private PreviewOverlay() {}

    /**
     * The overlay's session — the update path for the previewed operation:
     * op sources (M6 UI, macros, scripting — §5.5 "presets, macros and
     * scripting can later drive the same code path") call
     * {@link PreviewSession#setOperation}; the next frame re-renders.
     */
    public static PreviewSession session() {
        return session;
    }

    /**
     * Dev-only accessor (#110 nightly snapshot lane): the live mesh engine,
     * so the client smoke harness can record the §26.4 mesh counters
     * (vertices, build time, mesh memory) on its proof line. Never called
     * from production paths; the engine stays inert until recompute().
     */
    public static GhostMeshEngine meshEngine() {
        return meshEngine;
    }

    /** Outline pass (§5.1): selection bbox edges + recompute when dirty. */
    @SubscribeEvent
    static void onRenderLevel(RenderLevelStageEvent.AfterOpaqueBlocks event) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level != lastLevel) {
            lastLevel = level;
            demoSeeded = false; // a new level gets a fresh dev-demo chance
            session.setOperation(null); // per-world state does not cross levels
            session.setDisplayOutlines(List.of()); // selection display dies with the world
            lastMeshGeneration = -1L;
            meshEngine.cancel(); // in-flight meshes of the old level die here
            meshCache.clear(); // free the old level's meshes (§5.4)
        }
        if (session.operation() == null && DEV_PREVIEW_ENABLED && !demoSeeded) {
            seedDevDemoOperation();
        }
        // Display-only outlines (selection tool, #151 §32.6): the region
        // itself, drawn while no operation is committed yet. Independent
        // of the operation — the live drag box and committed boxes live
        // here, so they draw even when the operation is null (#211).
        for (SelectionOutline display : session.displayOutlines()) {
            for (int edge = 0; edge < SelectionOutline.edgeCount(); edge++) {
                Gizmos.line(display.start(edge), display.end(edge), OUTLINE_COLOR);
            }
        }
        PreviewOp operation = session.operation();
        if (operation == null) {
            return;
        }
        if (session.isDirty()) {
            recompute(operation); // publishes counts; a rejection clears the session
        }
        if (session.operation() == null) {
            return; // the recompute rejected the preview — nothing left to draw
        }
        SelectionOutline outline = session.outline();
        for (int edge = 0; edge < SelectionOutline.edgeCount(); edge++) {
            Gizmos.line(outline.start(edge), outline.end(edge), OUTLINE_COLOR);
        }
    }

    /**
     * Ghost mesh pass (§5.2 steps 3–4): render-thread draw of the cached
     * per-section meshes. Polls the worker's tagged batch — a batch from
     * a superseded job is dropped, and the newest REPLACES the cache
     * wholesale so stale sections die with the job (§5.4 "free
     * aggressively"). Cached meshes stay drawn until their replacement
     * arrives (no flicker on frequent chunk invalidations); op end,
     * rejection, level change and logout free everything. Stage: after
     * translucent blocks so ghosts blend against transparent world
     * geometry (§5.1 overlay pass); the outline stays at
     * AfterOpaqueBlocks.
     */
    @SubscribeEvent
    static void onRenderGhostMeshes(RenderLevelStageEvent.AfterTranslucentBlocks event) {
        if (session.operation() == null) {
            if (!meshCache.isEmpty()) {
                // Op end frees aggressively (§5.4): meshes go with the session.
                lastMeshGeneration = -1L;
                meshEngine.cancel();
                meshCache.clear();
            }
            return;
        }
        GhostMeshEngine.MeshBatch batch = meshEngine.pollResult();
        if (batch != null && batch.jobId() == lastMeshGeneration) {
            meshCache.replaceAll(batch.meshes(), meshBudget().memoryBudgetBytes());
        }
        if (!meshCache.isEmpty()) {
            GhostRenderer.draw(meshCache.meshes(), event.getModelViewMatrix());
        }
    }

    /** Count readout (§5.2 Level 3): changed and unknown, client-side keys. */
    @SubscribeEvent
    static void onRenderGui(RenderGuiEvent.Post event) {
        if (session.operation() == null || session.counts() == null) {
            return;
        }
        PreviewCounts.Counts counts = session.counts();
        GuiGraphics gui = event.getGuiGraphics();
        Font font = Minecraft.getInstance().font;
        Component text = Component.translatable(
                READOUT_KEY, formatCount(counts.changed()), formatCount(counts.unknown()));
        gui.drawString(font, text, 8, 8, 0xFFFFFFFF, true);
    }

    /**
     * Locale-formats a count for the HUD readout (§22.7: "number and unit
     * formatting follows the player's locale"). Vanilla renders non-Component
     * translatable arguments with plain {@code Object.toString()} — no
     * NumberFormat in the chat argument path — so raw longs would show
     * ungrouped digits in every locale. Grouping per the player's selected
     * language keeps the lang file's %s style; the per-draw formatter is
     * bounded by the HUD, not by patch size (AGENTS L74).
     */
    private static String formatCount(long count) {
        String tag = Minecraft.getInstance().getLanguageManager().getSelected();
        return NumberFormat.getInstance(Locale.forLanguageTag(tag.replace('_', '-')))
                .format(count);
    }

    /**
     * §5.2 step 5: client-side chunk load/unload invalidates the preview
     * counts. NeoForge's bus rejects listeners registered on abstract
     * event classes at registration time — the client crashed on load
     * (#119) — so the two concrete {@link ChunkEvent} subclasses share one
     * invalidation pass. The level filter keeps the singleplayer
     * integrated server's chunk events from marking the client-thread
     * session off-thread (§hard rule 3): the physical client's game bus
     * also sees the integrated server's events.
     *
     * <p>Known v1 limitation: an in-place block edit inside an already
     * loaded chunk has no client-side event in the NeoForge API (BlockEvent
     * is server-side), so counts stay stale until the next chunk or
     * operation invalidation — §5.3's dev-build mismatch logging and the
     * #109 hash agreement are the designed detection nets.
     */
    @SubscribeEvent
    static void onChunkLoad(ChunkEvent.Load event) {
        invalidateIfClientLevel(event);
    }

    /** Chunk unload — the same invalidation pass as {@link #onChunkLoad}. */
    @SubscribeEvent
    static void onChunkUnload(ChunkEvent.Unload event) {
        invalidateIfClientLevel(event);
    }

    private static void invalidateIfClientLevel(ChunkEvent<?> event) {
        if (event.getChunk().getLevel() instanceof ClientLevel) {
            session.markDirty(); // no-op while no operation is previewed
        }
    }

    /** Preview state is per-world: logout clears it (§5.5 separation). */
    @SubscribeEvent
    static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        session.setOperation(null);
        session.setDisplayOutlines(List.of());
        lastMeshGeneration = -1L;
        meshEngine.cancel();
        meshCache.clear();
    }

    /**
     * Deterministic dev demo operation: a 16×4×16 stone box centered on
     * the player (dev builds only, {@code DELTA_DEV_PREVIEW} gate).
     */
    private static void seedDevDemoOperation() {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        LocalPlayer player = minecraft.player;
        if (level == null || player == null) {
            return; // world not ready yet — retried on the next frame
        }
        if (!player.onGround()) {
            // Join placement varies (measured 2026-12-12 on the identical
            // fixture world: the player landed at (-10,69,-6) and (4,66,-6)
            // on consecutive runs; readouts 1,934/9 vs 1,984/0) and the
            // first render opportunity can catch the player mid-fall —
            // either makes the box, and every count and pixel that
            // depends on it, a function of frame pacing. Tick physics is
            // deterministic, so waiting for the landing makes the demo
            // box deterministic too (nightly-baseline precondition,
            // §17.13/§17.14).
            return;
        }
        BlockPos at = player.blockPosition();
        int x = at.getX();
        int y = at.getY();
        int z = at.getZ();
        Selection selection = Selection.box(x - 8, y, z - 8, x + 7, y + 3, z + 7);
        session.setOperation(new FillPreviewOp(new FillOperation(
                BlockDescriptor.of("minecraft:stone"), selection, 0L)));
        demoSeeded = true; // once per level: a rejected demo must not re-seed
    }

    /**
     * Recomputes the patch and its counts against the client world
     * (§5.1: the same core op code against a read-only view). Target
     * resolution failure (§22.6) rejects the preview AT THE BOUNDARY: the
     * typed error is logged once and the session cleared — an exception
     * must never escape a render callback (that would crash the client
     * instead of rejecting the preview). A rejected preview clears the
     * session — counts and meshes with it.
     *
     * <p>Budget note (§5.2, AGENTS L74): dirty-coalescing bounds the
     * recompute to once per frame; the diff's allocation is bounded by
     * the loaded-chunk set (§5.3 — unloaded positions emit nothing) and
     * the mesh build's by the vertex cap itself (GhostMeshEngine bounds
     * FULL allocation at one quad past it). Diff/cull (#106) stays here
     * on the client thread — event-driven, so its allocation is outside
     * the per-frame rule; the per-section mesh BUILD is the worker's job
     * (§5.2 steps 3–4; hard rule 3 — only immutable face records cross
     * the handoff).</p>
     */
    private static void recompute(PreviewOp operation) {
        ClientLevel level = Minecraft.getInstance().level;
        // Interned canonical states: reference equality is the identity
        // (§20.2 — descriptors resolve to registry-canonical states).
        PreviewWorldReader<BlockState> reader = PreviewWorldReader.forLevel(level);
        BiPredicate<BlockState, BlockState> sameState =
                (current, expected) -> current == expected;
        Patch patch;
        BlockState target;
        try {
            // §6.5 approximation: replace reads old states through a
            // client-side reader (unloaded → air descriptor — an air
            // descriptor never matches a non-air from-mask, so unloaded
            // regions contribute nothing, never garbage). Fill reads no
            // old state; the reader is null there (contract).
            patch = operation.toPatch(operation.kind() == PreviewOp.Kind.CHANGE
                    ? new ClientOldStateReader(reader)
                    : null);
            target = BlockStateResolver.resolve(operation.previewTarget());
        } catch (DeltaException e) {
            DeltaMod.LOGGER.error("Delta preview rejected: code={} reason={}",
                    e.code(), e.getMessage());
            session.setOperation(null);
            lastMeshGeneration = -1L;
            meshEngine.cancel();
            meshCache.clear();
            return;
        }
        session.publishCounts(PreviewCounts.count(patch, reader, target, sameState));
        // §5.2 steps 1–2 + handoff: diff/cull on the client thread, the
        // immutable face snapshot goes to the mesh worker (§hard rule 3).
        // An air target is a REMOVAL: solid ghost cubes would show the
        // opposite of the result, so removals preview as outline + counts
        // (§5.3-style; a distinct removal representation — hatching — is
        // deferred, tracked in the #106 review follow-up).
        List<GhostFace> faces = target.is(Blocks.AIR)
                ? List.of()
                : GhostDiff.visibleFaces(patch, reader, target, sameState);
        // Per-kind tint (§26.2; #151): change previews carry a
        // hue-and-luminance-distinct tint so fill and replace stay
        // separable under color-vision deficiency; pattern mode remains
        // the non-color mechanism (#142).
        int tint = operation.kind() == PreviewOp.Kind.CHANGE
                ? DeltaClientConfig.GHOST_TINT_CHANGE.getAsInt()
                : DeltaClientConfig.GHOST_TINT.getAsInt();
        lastMeshGeneration = meshEngine.submit(faces, meshBudget(), tint,
                DeltaClientConfig.PATTERN_MODE.getAsInt());
    }

    /**
     * Mesh budgets from config AT USE (§26.2 keys; the #47 read-at-use
     * pattern — file edits take effect on the next preview, never cached
     * across edits). AGENTS L86: limits come from configuration.
     */
    private static PreviewBudget meshBudget() {
        return new PreviewBudget(
                DeltaClientConfig.MAX_VERTICES.getAsInt(),
                DeltaClientConfig.MAX_BUILD_TIME_MS.getAsInt(),
                DeltaClientConfig.MEMORY_BUDGET_MB.getAsInt() * 1024L * 1024L,
                DegradationLevel.ofConfig(DeltaClientConfig.QUALITY.getAsInt()));
    }
}
