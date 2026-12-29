package com.aomarai.delta.client.edit.tool;

import com.aomarai.delta.client.edit.dispatch.ActionResult;
import com.aomarai.delta.client.edit.dispatch.EditEvent;
import com.aomarai.delta.client.ui.shell.DefaultKeybinds;
import com.aomarai.delta.client.ui.tool.ShapeSettings;
import com.aomarai.delta.core.PermissionNode;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import org.jspecify.annotations.NullMarked;

/**
 * The select tool (#227): two-corner / shape selection through the
 * shell's pick path. Persists the shape settings.
 */
@NullMarked
public final class SelectionTool extends AbstractTool {

    private final ToolContext context;

    public SelectionTool(ToolContext context) {
        super("select", "delta.ui.tool.select", "delta.ui.tool.select.desc",
                "select", DefaultKeybinds.TOOL_SELECT, ToolCategory.SELECTION,
                List.of(PermissionNode.TOOL_SELECT, PermissionNode.EDITOR_USE));
        this.context = context;
    }

    @Override
    public ActionResult handle(EditEvent event) {
        context.selectClick(event);
        return ActionResult.USED_STOP;
    }

    @Override
    public void writeSettings(CompoundTag tag) {
        ShapeSettings shape = context.toolState().shape();
        tag.putString("shape", shape.shape().name());
        tag.putInt("radius", shape.radius());
        tag.putInt("height", shape.height());
        tag.putBoolean("hollow", shape.hollow());
        tag.putInt("sides", shape.sides());
    }

    @Override
    public void loadSettings(CompoundTag tag) {
        if (!tag.contains("shape")) {
            return;
        }
        ShapeSettings.Shape shape = ShapeSettings.Shape.valueOf(
                tag.getString("shape").orElse(ShapeSettings.Shape.BOX.name()));
        ShapeSettings current = context.toolState().shape();
        context.toolState().setShape(new ShapeSettings(shape,
                tag.getInt("radius").orElse(current.radius()),
                tag.getInt("height").orElse(current.height()),
                current.axis(), tag.getBoolean("hollow").orElse(current.hollow()),
                tag.getInt("sides").orElse(current.sides())));
    }
}
