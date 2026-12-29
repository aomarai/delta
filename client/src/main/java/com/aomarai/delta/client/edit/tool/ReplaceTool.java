package com.aomarai.delta.client.edit.tool;

import com.aomarai.delta.client.edit.dispatch.ActionResult;
import com.aomarai.delta.client.edit.dispatch.EditEvent;
import com.aomarai.delta.client.ui.shell.DefaultKeybinds;
import com.aomarai.delta.client.ui.tool.ReplaceSettings;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.PermissionNode;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import org.jspecify.annotations.NullMarked;

/**
 * The replace tool (#227): replaces one block type with another
 * inside the selection. Persists the from/to descriptor pair.
 */
@NullMarked
public final class ReplaceTool extends AbstractTool {

    private final ToolContext context;

    public ReplaceTool(ToolContext context) {
        super("replace", "delta.ui.tool.replace", "delta.ui.tool.replace.desc",
                "replace", DefaultKeybinds.TOOL_REPLACE, ToolCategory.EDIT,
                List.of(PermissionNode.TOOL_REPLACE, PermissionNode.EDITOR_USE));
        this.context = context;
    }

    @Override
    public ActionResult handle(EditEvent event) {
        context.commit("replace");
        return ActionResult.USED_STOP;
    }

    @Override
    public void writeSettings(CompoundTag tag) {
        ReplaceSettings replace = context.toolState().replace();
        if (replace != null) {
            tag.putString("from", replace.from().name());
            tag.putString("to", replace.to().name());
        }
    }

    @Override
    public void loadSettings(CompoundTag tag) {
        if (tag.contains("from") && tag.contains("to")) {
            context.toolState().setReplace(new ReplaceSettings(
                    BlockDescriptor.of(tag.getString("from").orElse("minecraft:air")),
                    BlockDescriptor.of(tag.getString("to").orElse("minecraft:air"))));
        }
    }
}
