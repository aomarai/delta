package com.aomarai.delta.client.preview;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.Selection;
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
 * <p>Invalidation (§5.2 step 5) is event-driven: chunk load/unload marks
 * the session dirty; parameters and selection change through
 * {@link PreviewSession#setOperation}; nothing rebuilds per tick. The
 * dirty flag coalesces multiple invalidations into at most one
 * recompute per frame.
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
     * Lang key for the HUD readout (§22.7: resolved client-side; the lang
     * entry ships with the #108 client lang packaging).
     */
    static final String READOUT_KEY = "delta.preview.readout";

    /** Dev-gate environment variable (server dev-harness pattern). */
    static final String DEV_PREVIEW_ENV = "DELTA_DEV_PREVIEW";

    /** Read once at class init — the gate is fixed for the session. */
    private static final boolean DEV_PREVIEW_ENABLED =
            System.getenv(DEV_PREVIEW_ENV) != null;

    /** Client-thread-only session (§hard rule 3); owned by this handler. */
    private static PreviewSession session = new PreviewSession();

    private PreviewOverlay() {}

    /** Outline pass (§5.1): selection bbox edges + recompute when dirty. */
    @SubscribeEvent
    static void onRenderLevel(RenderLevelStageEvent.AfterOpaqueBlocks event) {
        if (session.operation() == null && DEV_PREVIEW_ENABLED) {
            seedDevDemoOperation();
        }
        FillOperation operation = session.operation();
        if (operation == null) {
            return;
        }
        if (session.isDirty()) {
            session.publishCounts(recompute(operation));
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
                READOUT_KEY, counts.changed(), counts.unknown());
        gui.drawString(font, text, 8, 8, 0xFFFFFFFF, true);
    }

    /** §5.2 step 5: chunk load/unload invalidates the preview counts. */
    @SubscribeEvent
    static void onChunkChange(ChunkEvent<?> event) {
        session.markDirty(); // no-op while no operation is previewed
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
    }

    /**
     * Recomputes the patch and its counts against the client world
     * (§5.1: the same core op code against a read-only view). Target
     * resolution is fail-fast (§22.6): an unresolvable descriptor rejects
     * the preview instead of showing a wrong count.
     */
    private static PreviewCounts.Counts recompute(FillOperation operation) {
        ClientLevel level = Minecraft.getInstance().level;
        Patch patch = operation.toPatch();
        BlockState target = BlockStateResolver.resolve(operation.target());
        // Interned canonical states: reference equality is the identity
        // (§20.2 — descriptors resolve to registry-canonical states).
        return PreviewCounts.count(patch, PreviewWorldReader.forLevel(level),
                target, (current, expected) -> current == expected);
    }
}
