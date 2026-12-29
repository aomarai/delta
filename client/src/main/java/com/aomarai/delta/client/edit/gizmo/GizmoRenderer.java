package com.aomarai.delta.client.edit.gizmo;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.client.ui.shell.EditorShellScreen;
import com.aomarai.delta.core.Selection;
import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * World-pass rendering for the gizmo primitive (#226): draws the
 * move arrows (and a center handle) at the selection's centre while
 * the shell shows the move tool, through the same {@link Gizmos}
 * collection the preview outline uses. The {@link Gizmo} instance is
 * held across frames so its vertex buffers rebuild only when the
 * handle scale changes. Hit-testing stays in {@code MoveGizmo} until
 * the drag integration lands with the tool work (#233/#235).
 */
@EventBusSubscriber(modid = DeltaMod.MODID, value = Dist.CLIENT)
public final class GizmoRenderer {

    private static final int COLOR_X = 0xFFFF5555;
    private static final int COLOR_Y = 0xFF55FF55;
    private static final int COLOR_Z = 0xFF5555FF;
    private static final int COLOR_CENTER = 0xFFFFFFFF;

    private static final Gizmo GIZMO = new Gizmo(
            new GizmoTarget.Move1D(GizmoVec.ZERO, GizmoVec.X, 0));

    private GizmoRenderer() {}

    @SubscribeEvent
    static void onRenderLevel(RenderLevelStageEvent.AfterOpaqueBlocks event) {
        EditorShellScreen screen = EditorShellScreen.openShell();
        Selection selection = screen == null ? null : screen.moveGizmoSelection();
        if (selection == null) {
            return;
        }
        GizmoVec center = new GizmoVec(
                (selection.minX() + selection.maxX() + 1) / 2.0,
                (selection.minY() + selection.maxY() + 1) / 2.0,
                (selection.minZ() + selection.maxZ() + 1) / 2.0);
        Minecraft minecraft = Minecraft.getInstance();
        Vec3 eye = minecraft.player == null
                ? new Vec3(center.x(), center.y(), center.z())
                : minecraft.player.getEyePosition();
        double distance = new GizmoVec(eye.x, eye.y, eye.z).distanceTo(center);
        GIZMO.update(center, 1.0 / 60.0);
        GIZMO.updateHandleScale(distance);
        GIZMO.setTarget(new GizmoTarget.Move1D(center, GizmoVec.X, 0));
        java.util.List<GizmoVec> vertices = GIZMO.arrowVertices();
        int[] colors = {COLOR_X, COLOR_Y, COLOR_Z};
        for (int i = 0; i < 3; i++) {
            Gizmos.arrow(toVec3(vertices.get(i * 2)), toVec3(vertices.get(i * 2 + 1)), colors[i]);
        }
        double handle = GIZMO.handleScale() * 0.25;
        Gizmos.line(toVec3(center), toVec3(center.add(GizmoVec.X.scale(handle))), COLOR_CENTER);
        Gizmos.line(toVec3(center), toVec3(center.add(GizmoVec.Y.scale(handle))), COLOR_CENTER);
        Gizmos.line(toVec3(center), toVec3(center.add(GizmoVec.Z.scale(handle))), COLOR_CENTER);
    }

    private static Vec3 toVec3(GizmoVec v) {
        return new Vec3(v.x(), v.y(), v.z());
    }
}
