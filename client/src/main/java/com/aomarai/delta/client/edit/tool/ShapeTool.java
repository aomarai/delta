package com.aomarai.delta.client.edit.tool;

import com.aomarai.delta.client.edit.dispatch.ActionResult;
import com.aomarai.delta.client.edit.dispatch.EditEvent;
import com.aomarai.delta.client.ui.shell.DefaultKeybinds;
import com.aomarai.delta.core.PermissionNode;
import com.aomarai.delta.core.ShapeKind;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import org.jspecify.annotations.NullMarked;

/**
 * The shape tool (M12, #235): all 18 {@link ShapeKind}s on the M10
 * rasterization engine, gizmo placement (the gizmo primitive moves
 * the shape's anchor), terrain distance-field snapping, and cutout
 * mode. Placement dispatches through the tool context; the picker
 * window lives in {@code ui.panels.ShapePicker}.
 */
@NullMarked
public final class ShapeTool extends AbstractTool {

    private ShapeKind kind = ShapeKind.SPHERE;
    private double radius = 1.0;
    private boolean cutout = false;
    private boolean terrainSnap = false;

    public ShapeTool() {
        super("shape", "delta.ui.tool.shape", "delta.ui.tool.shape.desc",
                "shape", DefaultKeybinds.TOOL_BRUSH, ToolCategory.SHAPE,
                List.of(PermissionNode.TOOL_SHAPE, PermissionNode.EDITOR_USE));
    }

    @Override
    public ActionResult handle(EditEvent event) {
        // Placement runs through the shell's shape preview (#190);
        // the tool consumes the click so the dispatch chain stops.
        return ActionResult.USED_STOP;
    }

    public ShapeKind kind() {
        return kind;
    }

    public void setKind(ShapeKind kind) {
        this.kind = kind;
    }

    public double radius() {
        return radius;
    }

    public void setRadius(double radius) {
        this.radius = radius;
    }

    public boolean cutout() {
        return cutout;
    }

    public void setCutout(boolean cutout) {
        this.cutout = cutout;
    }

    public boolean terrainSnap() {
        return terrainSnap;
    }

    public void setTerrainSnap(boolean terrainSnap) {
        this.terrainSnap = terrainSnap;
    }

    @Override
    public void writeSettings(CompoundTag tag) {
        tag.putString("kind", kind.name());
        tag.putDouble("radius", radius);
        tag.putBoolean("cutout", cutout);
        tag.putBoolean("terrainSnap", terrainSnap);
    }

    @Override
    public void loadSettings(CompoundTag tag) {
        if (tag.contains("kind")) {
            kind = ShapeKind.valueOf(tag.getString("kind").orElse(ShapeKind.SPHERE.name()));
        }
        if (tag.contains("radius")) {
            radius = tag.getDouble("radius").orElse(1.0);
        }
        if (tag.contains("cutout")) {
            cutout = tag.getBoolean("cutout").orElse(false);
        }
        if (tag.contains("terrainSnap")) {
            terrainSnap = tag.getBoolean("terrainSnap").orElse(false);
        }
    }
}
