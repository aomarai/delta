package com.aomarai.delta.client.edit.tool;

import com.aomarai.delta.core.HistoryBuffer;
import com.aomarai.delta.core.HistoryEntry;
import com.aomarai.delta.core.PermissionNode;
import com.aomarai.delta.client.edit.dispatch.ActionResult;
import com.aomarai.delta.client.edit.dispatch.EditEvent;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import org.jspecify.annotations.NullMarked;

/**
 * Shared boilerplate for concrete tools (M10, #227): identity,
 * keybind, category, permissions, and the per-tool history buffer.
 * Subclasses implement {@link #handle} and the NBT settings pair.
 */
@NullMarked
public abstract class AbstractTool implements Tool {

    private final String id;
    private final String labelKey;
    private final String descriptionKey;
    private final String icon;
    private final String keybindAction;
    private final ToolCategory category;
    private final List<PermissionNode> requiredPermissions;
    private final HistoryBuffer<HistoryEntry<String>> historyBuffer = new HistoryBuffer<>();

    protected AbstractTool(String id, String labelKey, String descriptionKey,
            String icon, String keybindAction, ToolCategory category,
            List<PermissionNode> requiredPermissions) {
        this.id = id;
        this.labelKey = labelKey;
        this.descriptionKey = descriptionKey;
        this.icon = icon;
        this.keybindAction = keybindAction;
        this.category = category;
        this.requiredPermissions = List.copyOf(requiredPermissions);
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String labelKey() {
        return labelKey;
    }

    @Override
    public String descriptionKey() {
        return descriptionKey;
    }

    @Override
    public String icon() {
        return icon;
    }

    @Override
    public String keybindAction() {
        return keybindAction;
    }

    @Override
    public ToolCategory category() {
        return category;
    }

    @Override
    public List<PermissionNode> requiredPermissions() {
        return requiredPermissions;
    }

    @Override
    public HistoryBuffer<HistoryEntry<String>> historyBuffer() {
        return historyBuffer;
    }

    @Override
    public void reset() {
        // Stateless by default; drag-owning tools override.
    }

    @Override
    public void toolDeselected() {
        // No teardown by default.
    }

    @Override
    public void writeSettings(CompoundTag tag) {
        // Stateless by default; settings-owning tools override.
    }

    @Override
    public void loadSettings(CompoundTag tag) {
        // Stateless by default; settings-owning tools override.
    }

    /** Handle one event; the base tool consumes clicks it acts on. */
    @Override
    public abstract ActionResult handle(EditEvent event);
}
