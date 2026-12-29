package com.aomarai.delta.client.edit.tool;

import com.aomarai.delta.client.edit.dispatch.ActionResult;
import com.aomarai.delta.client.edit.dispatch.EditEvent;
import com.aomarai.delta.client.ui.shell.DefaultKeybinds;
import com.aomarai.delta.core.PermissionNode;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * The undo rail entry (#227): triggers the undo command. Stateless.
 */
@NullMarked
public final class UndoTool extends AbstractTool {

    private final ToolContext context;

    public UndoTool(ToolContext context) {
        super("undo", "delta.ui.tool.undo", "delta.ui.tool.undo.desc",
                "undo", DefaultKeybinds.UNDO, ToolCategory.HISTORY,
                List.of(PermissionNode.TOOL_UNDO, PermissionNode.EDITOR_HISTORY_UNDO));
        this.context = context;
    }

    @Override
    public ActionResult handle(EditEvent event) {
        context.triggerUndo();
        return ActionResult.USED_STOP;
    }
}
