package com.aomarai.delta.client.edit.tool;

import com.aomarai.delta.client.edit.dispatch.ActionResult;
import com.aomarai.delta.client.edit.dispatch.EditEvent;
import com.aomarai.delta.client.ui.shell.DefaultKeybinds;
import com.aomarai.delta.client.ui.tool.MoveSettings;
import com.aomarai.delta.core.PermissionNode;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import org.jspecify.annotations.NullMarked;

/**
 * The move tool (#227): gizmo-driven selection translation. Persists
 * the snap-to-grid toggle.
 */
@NullMarked
public final class MoveTool extends AbstractTool {

    private final ToolContext context;

    public MoveTool(ToolContext context) {
        super("move", "delta.ui.tool.move", "delta.ui.tool.move.desc",
                "move", DefaultKeybinds.TOOL_MOVE, ToolCategory.EDIT,
                List.of(PermissionNode.TOOL_MOVE, PermissionNode.EDITOR_USE));
        this.context = context;
    }

    @Override
    public ActionResult handle(EditEvent event) {
        context.moveClick(event);
        return ActionResult.USED_STOP;
    }

    @Override
    public void writeSettings(CompoundTag tag) {
        tag.putBoolean("snapToGrid", context.toolState().move().snapToGrid());
    }

    @Override
    public void loadSettings(CompoundTag tag) {
        if (tag.contains("snapToGrid")) {
            context.toolState().setMove(new MoveSettings(
                    tag.getBoolean("snapToGrid").orElse(false)));
        }
    }
}
