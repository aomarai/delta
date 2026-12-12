package com.aomarai.delta.client.preview;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.Selection;
import java.text.NumberFormat;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.chat.Component;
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
 * changed/unknown count readout on the HUD.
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

    /** Outline pass (§5.1): selection bbox edges + recompute when dirty. */
    @SubscribeEvent
    static void onRenderLevel(RenderLevelStageEvent.AfterOpaqueBlocks event) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level != lastLevel) {
            lastLevel = level;
            demoSeeded = false; // a new level gets a fresh dev-demo chance
            session.setOperation(null); // per-world state does not cross levels
        }
        if (session.operation() == null && DEV_PREVIEW_ENABLED && !demoSeeded) {
            seedDevDemoOperation();
        }
        FillOperation operation = session.operation();
        if (operation == null) {
            return;
        }
        if (session.isDirty()) {
            PreviewCounts.Counts counts = recompute(operation);
            if (counts != null) {
                session.publishCounts(counts);
            }
        }
        if (session.operation() == null) {
            return; // the recompute rejected the preview — nothing left to draw
        }
        SelectionOutline outline = session.outline();
        for (int edge = 0; edge < SelectionOutline.edgeCount(); edge++) {
            Gizmos.line(outline.start(edge), outline.end(edge), OUTLINE_COLOR);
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
     * counts. The level filter keeps the singleplayer integrated server's
     * chunk events from marking the client-thread session off-thread
     * (§hard rule 3): the physical client's game bus also sees the
     * integrated server's events.
     *
     * <p>Known v1 limitation: an in-place block edit inside an already
     * loaded chunk has no client-side event in the NeoForge API (BlockEvent
     * is server-side), so counts stay stale until the next chunk or
     * operation invalidation — §5.3's dev-build mismatch logging and the
     * #109 hash agreement are the designed detection nets.
     */
    @SubscribeEvent
    static void onChunkChange(ChunkEvent<?> event) {
        if (event.getChunk().getLevel() instanceof ClientLevel) {
            session.markDirty(); // no-op while no operation is previewed
        }
    }

    /** Preview state is per-world: logout clears it (§5.5 separation). */
    @SubscribeEvent
    static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        session.setOperation(null);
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
        BlockPos at = player.blockPosition();
        int x = at.getX();
        int y = at.getY();
        int z = at.getZ();
        Selection selection = Selection.box(x - 8, y, z - 8, x + 7, y + 3, z + 7);
        session.setOperation(new FillOperation(
                BlockDescriptor.of("minecraft:stone"), selection, 0L));
        demoSeeded = true; // once per level: a rejected demo must not re-seed
    }

    /**
     * Recomputes the patch and its counts against the client world
     * (§5.1: the same core op code against a read-only view). Target
     * resolution failure (§22.6) rejects the preview AT THE BOUNDARY: the
     * typed error is logged once and the session cleared — an exception
     * must never escape a render callback (that would crash the client
     * instead of rejecting the preview). Returns {@code null} when the
     * preview was rejected.
     *
     * <p>Budget note (§5.2, AGENTS L74): dirty-coalescing bounds the
     * recompute to once per frame and the §26.1 selection cap bounds the
     * patch size; the streaming per-section worker-thread diff is the
     * mesh pipeline's job (#106 — §5.2 "diff → cull → per-section worker
     * meshing"). This synchronous path stays for the outline-first slice.
     */
    private static PreviewCounts.Counts recompute(FillOperation operation) {
        BlockState target;
        try {
            target = BlockStateResolver.resolve(operation.target());
        } catch (DeltaException e) {
            DeltaMod.LOGGER.error("Delta preview rejected: code={} reason={}",
                    e.code(), e.getMessage());
            session.setOperation(null);
            return null;
        }
        ClientLevel level = Minecraft.getInstance().level;
        Patch patch = operation.toPatch();
        // Interned canonical states: reference equality is the identity
        // (§20.2 — descriptors resolve to registry-canonical states).
        return PreviewCounts.count(patch, PreviewWorldReader.forLevel(level),
                target, (current, expected) -> current == expected);
    }
}
