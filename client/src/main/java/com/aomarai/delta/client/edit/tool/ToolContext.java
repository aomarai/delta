package com.aomarai.delta.client.edit.tool;

import com.aomarai.delta.client.edit.dispatch.EditEvent;
import com.aomarai.delta.client.ui.tool.ToolState;
import org.jspecify.annotations.NullMarked;

/**
 * The session surface tools need (M10, #227): the tool state, op
 * commits, and the click entry points the shell owns. Tools never
 * touch the world directly — commits go through the server path.
 */
@NullMarked
public interface ToolContext {

    ToolState toolState();

    /** Commit a named op (fill, replace, …) through the server path. */
    void commit(String op);

    /** The move tool's gizmo click. */
    void moveClick(EditEvent event);

    /** The select tool's click (cursor pick + corner flow). */
    void selectClick(EditEvent event);

    /** Trigger the undo command (the Undo rail entry). */
    void triggerUndo();

    /** Trigger redo (pending until M9 — feedback, never silence). */
    void triggerRedo();
}
