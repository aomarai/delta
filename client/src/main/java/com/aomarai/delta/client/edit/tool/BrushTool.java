package com.aomarai.delta.client.edit.tool;

import com.aomarai.delta.client.edit.dispatch.ActionResult;
import com.aomarai.delta.client.edit.dispatch.EditEvent;
import com.aomarai.delta.client.ui.shell.DefaultKeybinds;
import com.aomarai.delta.core.PermissionNode;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import org.jspecify.annotations.NullMarked;

/**
 * The brush tool (#227): paints with a brush shape. Persists the
 * brush radius and shape. Click behavior lands with the painters
 * (#234); the tool is registered and consumed until then.
 */
@NullMarked
public final class BrushTool extends AbstractTool {

    private double radius = 1.0;
    private BrushKind shape = BrushKind.SPHERE;

    public BrushTool() {
        super("brush", "delta.ui.tool.brush", "delta.ui.tool.brush.desc",
                "brush", DefaultKeybinds.TOOL_BRUSH, ToolCategory.PAINT,
                List.of(PermissionNode.TOOL_BRUSH, PermissionNode.EDITOR_USE));
    }

    @Override
    public ActionResult handle(EditEvent event) {
        // Painter behavior lands in #234; consumed until then.
        return ActionResult.USED_STOP;
    }

    public double radius() {
        return radius;
    }

    public BrushKind shape() {
        return shape;
    }

    public void setRadius(double radius) {
        this.radius = radius;
    }

    public void setShape(BrushKind shape) {
        this.shape = shape;
    }

    @Override
    public void writeSettings(CompoundTag tag) {
        tag.putDouble("radius", radius);
        tag.putString("shape", shape.name());
    }

    @Override
    public void loadSettings(CompoundTag tag) {
        if (tag.contains("radius")) {
            radius = tag.getDouble("radius").orElse(1.0);
        }
        if (tag.contains("shape")) {
            shape = BrushKind.valueOf(tag.getString("shape").orElse(BrushKind.SPHERE.name()));
        }
    }
}
