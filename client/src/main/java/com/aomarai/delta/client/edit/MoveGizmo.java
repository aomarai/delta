package com.aomarai.delta.client.edit;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.client.ui.shell.EditorShellScreen;
import com.aomarai.delta.core.Selection;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * The move tool's axis gizmo (#151 P0, §32.6:4239-4242 "move gizmo
 * axes"): three world-space arrows at the selection's centre — click an
 * arrow to nudge the selection one block along that axis (Shift+click:
 * negative). Arrow-key nudging (camera-relative XZ) lives in the
 * screen; Snapping to the 16-block section grid is the move settings'
 * toggle. Sub-block fine steps do not apply to integer selections
 * (documented deferral).
 *
 * <p>Drawn through the same {@link Gizmos} collection the preview
 * outline uses (world pass — the screen's GUI pass cannot reach world
 * gizmos), so the arrows depth-sort with world geometry for free.
 * Hit-testing projects each arrow tip to screen space
 * ({@code GameRenderer.projectPointToScreen}) and compares the
 * distance against the click in GUI pixels; the projection's
 * coordinate space is verified by the nightly shell capture.
 *
 * <p>CVD: the three arrows are geometrically distinct (three axes);
 * the colors are a redundant cue, never the sole one (§32.5).
 */
@EventBusSubscriber(modid = DeltaMod.MODID, value = Dist.CLIENT)
public final class MoveGizmo {

    /** The axis labels, in draw order. */
    private static final String[] AXES = {"X", "Y", "Z"};

    /** Arrow length in blocks. */
    static final double ARROW_LENGTH = 3.0;

    /** Click tolerance around a projected arrow tip, GUI pixels. */
    static final int HANDLE_HIT_PX = 14;

    // Axis colors — redundant with the axis direction itself.
    private static final int COLOR_X = 0xFFFF5555;
    private static final int COLOR_Y = 0xFF55FF55;
    private static final int COLOR_Z = 0xFF5555FF;

    private MoveGizmo() {}

    /** World pass: draw the arrows while the shell shows the move tool. */
    @SubscribeEvent
    static void onRenderLevel(RenderLevelStageEvent.AfterOpaqueBlocks event) {
        EditorShellScreen screen = EditorShellScreen.openShell();
        Selection selection = screen == null ? null : screen.moveGizmoSelection();
        if (selection == null) {
            return;
        }
        Vec3 center = centerOf(selection);
        Gizmos.arrow(center, center.add(ARROW_LENGTH, 0, 0), COLOR_X);
        Gizmos.arrow(center, center.add(0, ARROW_LENGTH, 0), COLOR_Y);
        Gizmos.arrow(center, center.add(0, 0, ARROW_LENGTH), COLOR_Z);
    }

    /**
     * Which axis arrow (if any) the click hit: "+X"/"-X"/"+Y"/"-Y"/
     * "+Z"/"-Z" — Shift flips to the negative direction. Empty when
     * the click is away from every tip (a miss is a no-op, never a
     * guess — §32.11).
     */
    public static Optional<String> hitAxis(Minecraft minecraft, Selection selection,
            double clickX, double clickY, boolean shiftHeld) {
        Vec3 center = centerOf(selection);
        String bestAxis = null;
        double bestDist = Double.MAX_VALUE;
        for (String axis : AXES) {
            Vec3 tip = center.add(tipOffset(axis, ARROW_LENGTH));
            Vec3 projected = minecraft.gameRenderer.projectPointToScreen(tip);
            double dist = Math.hypot(projected.x - clickX, projected.y - clickY);
            if (dist <= HANDLE_HIT_PX && dist < bestDist) {
                bestDist = dist;
                bestAxis = axis;
            }
        }
        if (bestAxis == null) {
            return Optional.empty();
        }
        return Optional.of(shiftHeld ? "-" + bestAxis : "+" + bestAxis);
    }

    private static Vec3 tipOffset(String axis, double length) {
        return switch (axis) {
            case "X" -> new Vec3(length, 0, 0);
            case "Y" -> new Vec3(0, length, 0);
            default -> new Vec3(0, 0, length);
        };
    }

    /** The centre of an inclusive box selection (whole-block centre). */
    static Vec3 centerOf(Selection selection) {
        return new Vec3(
                (selection.minX() + selection.maxX() + 1) / 2.0,
                (selection.minY() + selection.maxY() + 1) / 2.0,
                (selection.minZ() + selection.maxZ() + 1) / 2.0);
    }
}
