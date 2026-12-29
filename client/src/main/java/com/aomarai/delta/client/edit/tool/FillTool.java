package com.aomarai.delta.client.edit.tool;

import com.aomarai.delta.client.edit.dispatch.ActionResult;
import com.aomarai.delta.client.edit.dispatch.EditEvent;
import com.aomarai.delta.client.ui.shell.DefaultKeybinds;
import com.aomarai.delta.client.ui.tool.FillSettings;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.PermissionNode;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import org.jspecify.annotations.NullMarked;

/**
 * The fill tool (#227): fills the selection with the chosen block.
 * Persists the fill target descriptor.
 */
@NullMarked
public final class FillTool extends AbstractTool {

    private final ToolContext context;

    public FillTool(ToolContext context) {
        super("fill", "delta.ui.tool.fill", "delta.ui.tool.fill.desc",
                "fill", DefaultKeybinds.TOOL_FILL, ToolCategory.EDIT,
                List.of(PermissionNode.TOOL_FILL, PermissionNode.EDITOR_USE));
        this.context = context;
    }

    @Override
    public ActionResult handle(EditEvent event) {
        context.commit("fill");
        return ActionResult.USED_STOP;
    }

    @Override
    public void writeSettings(CompoundTag tag) {
        FillSettings fill = context.toolState().fill();
        if (fill != null) {
            tag.putString("target", fill.target().name());
        }
    }

    @Override
    public void loadSettings(CompoundTag tag) {
        if (tag.contains("target")) {
            context.toolState().setFill(new FillSettings(
                    BlockDescriptor.of(tag.getString("target").orElse("minecraft:air"))));
        }
    }
}
