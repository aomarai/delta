package com.aomarai.delta.client.edit.tool;

import com.aomarai.delta.client.edit.dispatch.ActionResult;
import com.aomarai.delta.client.edit.dispatch.EditEvent;
import com.aomarai.delta.client.ui.shell.DefaultKeybinds;
import com.aomarai.delta.core.PermissionNode;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * The redo rail entry (#227): triggers redo (pending until M9 —
 * feedback, never silence). Stateless.
 */
@NullMarked
public final class RedoTool extends AbstractTool {

    private final ToolContext context;

    public RedoTool(ToolContext context) {
        super("redo", "delta.ui.tool.redo", "delta.ui.tool.redo.desc",
                "redo", DefaultKeybinds.REDO, ToolCategory.HISTORY,
                List.of(PermissionNode.TOOL_REDO, PermissionNode.EDITOR_HISTORY_UNDO));
        this.context = context;
    }

    @Override
    public ActionResult handle(EditEvent event) {
        context.triggerRedo();
        return ActionResult.USED_STOP;
    }
}
