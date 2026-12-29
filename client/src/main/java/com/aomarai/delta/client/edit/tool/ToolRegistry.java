package com.aomarai.delta.client.edit.tool;

import com.aomarai.delta.core.PermissionNode;
import com.aomarai.delta.core.PermissionSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;

/**
 * The fixed-order tool registry (M10, #227): 33 slots in a fixed
 * order; tools register into slots, and the rail renders registered
 * tools in slot order. Registration validates unique ids, unique
 * keybind actions, and slot membership. Selection is
 * permission-checked against the tool's {@code requiredPermissions}.
 * M12 issues register their tools into the remaining slots.
 */
@NullMarked
public final class ToolRegistry {

    /** Fixed slot order (33 tools). */
    public static final List<String> SLOTS = List.of(
            "select", "fill", "replace", "move", "brush",
            "shape", "noise", "biome", "gradient", "script",
            "ruler", "magic-select", "lasso",
            "path", "model", "elevation", "slope", "smooth",
            "distort", "roughen", "blend", "shatter", "extrude",
            "weld", "melt", "sculpt", "freehand", "rock",
            "fluid-ball", "floodfill", "paste",
            "undo", "redo");

    private final Map<String, Tool> byId = new LinkedHashMap<>();
    private final Map<String, String> keybindOwner = new LinkedHashMap<>();

    /** Register a tool; rejects duplicate ids, keybinds, and unknown slots. */
    public void register(Tool tool) {
        if (!SLOTS.contains(tool.id())) {
            throw new IllegalArgumentException("unknown tool slot: " + tool.id());
        }
        if (byId.containsKey(tool.id())) {
            throw new IllegalArgumentException("duplicate tool id: " + tool.id());
        }
        if (keybindOwner.containsKey(tool.keybindAction())) {
            throw new IllegalArgumentException("keybind already bound: " + tool.keybindAction());
        }
        byId.put(tool.id(), tool);
        keybindOwner.put(tool.keybindAction(), tool.id());
    }

    /** Registered tools in fixed slot order. */
    public List<Tool> tools() {
        List<Tool> out = new ArrayList<>();
        for (String slot : SLOTS) {
            Tool tool = byId.get(slot);
            if (tool != null) {
                out.add(tool);
            }
        }
        return List.copyOf(out);
    }

    public Optional<Tool> byId(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    /** The tool bound to a keybind action, or empty. */
    public Optional<Tool> byKeybind(String action) {
        String id = keybindOwner.get(action);
        return id == null ? Optional.empty() : Optional.ofNullable(byId.get(id));
    }

    /** True when every required permission is granted. */
    public boolean canSelect(Tool tool, PermissionSet permissions) {
        for (PermissionNode node : tool.requiredPermissions()) {
            if (!permissions.isAllowed(node)) {
                return false;
            }
        }
        return true;
    }
}
