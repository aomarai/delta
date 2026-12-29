package com.aomarai.delta.client.edit.tool;

import com.aomarai.delta.client.edit.dispatch.ActionResult;
import com.aomarai.delta.client.edit.dispatch.EditEvent;
import com.aomarai.delta.core.HistoryBuffer;
import com.aomarai.delta.core.PermissionNode;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import org.jspecify.annotations.NullMarked;

/**
 * A tool (M10, #227): one rail entry with real behavior. Tools act
 * through the dispatch chain ({@link #handle}), persist settings in
 * NBT, declare the permissions they need, and own a history buffer.
 * The shell supplies a {@link ToolContext} for session access; tools
 * never touch the world directly (ops go through the server path).
 */
@NullMarked
public interface Tool {

    /** Stable tool id (registry slot key). */
    String id();

    /** Translation key for the rail label. */
    String labelKey();

    /** Translation key for the one-line description. */
    String descriptionKey();

    /** Icon id for the rail. */
    String icon();

    /** Keybind action that selects this tool. */
    String keybindAction();

    /** Rail category. */
    ToolCategory category();

    /** Permissions required to select this tool. */
    List<PermissionNode> requiredPermissions();

    /** The tool's undo history buffer. */
    HistoryBuffer<?> historyBuffer();

    /** Handle one dispatch-chain event. */
    ActionResult handle(EditEvent event);

    /** Reset transient tool state (e.g. a pending drag). */
    void reset();

    /** Called when the tool stops being the active one. */
    void toolDeselected();

    /** Persist settings into NBT. */
    void writeSettings(CompoundTag tag);

    /** Restore settings from NBT. */
    void loadSettings(CompoundTag tag);
}
