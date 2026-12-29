package com.aomarai.delta.client.ui.shell;

import com.aomarai.delta.client.edit.tool.ToolRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The keybind registry (M11, #230): every action as an
 * (id, default, description) definition — the {@link DefaultKeybinds}
 * table, generated tool binds for the 33 fixed slots, and gizmo
 * nudge binds. Conflict detection against vanilla goes through
 * {@link KeybindConflicts}; the remap UI is {@link KeybindEditorModel}.
 */
public final class KeybindRegistry {

    // GLFW codes (ASCII letters are their own GLFW codes).
    public static final int KEY_1 = 49;
    public static final int KEY_9 = 57;
    public static final int KEY_LEFT = 263;
    public static final int KEY_UP = 264;
    public static final int KEY_RIGHT = 262;
    public static final int KEY_DOWN = 265;
    public static final int KEY_PAGE_UP = 266;
    public static final int KEY_PAGE_DOWN = 267;

    /** Gizmo nudge actions. */
    public static final String GIZMO_NUDGE_LEFT = "ui.gizmo.nudge_left";
    public static final String GIZMO_NUDGE_RIGHT = "ui.gizmo.nudge_right";
    public static final String GIZMO_NUDGE_UP = "ui.gizmo.nudge_up";
    public static final String GIZMO_NUDGE_DOWN = "ui.gizmo.nudge_down";
    public static final String GIZMO_NUDGE_PAGE_UP = "ui.gizmo.nudge_page_up";
    public static final String GIZMO_NUDGE_PAGE_DOWN = "ui.gizmo.nudge_page_down";

    private final Map<String, KeybindDef> defs = new LinkedHashMap<>();

    public KeybindRegistry() {
        for (Map.Entry<String, Keybind> e : DefaultKeybinds.table().entrySet()) {
            defs.put(e.getKey(), new KeybindDef(e.getKey(), e.getValue(),
                    "delta.ui.keybind." + e.getKey()));
        }
        addToolBinds();
        addGizmoBinds();
    }

    /**
     * Generate tool binds from the fixed slot order: Digit1–Digit9
     * for the first nine slots, then F1–F9 for the rest (vanilla
     * binds no F-keys). Slots with an explicit DefaultKeybinds
     * action (select/fill/brush/replace/move) keep theirs.
     */
    private void addToolBinds() {
        java.util.Set<Integer> used = new java.util.HashSet<>();
        for (KeybindDef def : defs.values()) {
            used.add(def.defaultBind().keyCode());
        }
        List<String> slots = ToolRegistry.SLOTS;
        int nextKey = 0; // 0 = Digit1, 9 = F1, ...
        for (String slot : slots) {
            String action = "ui.tool." + slot;
            if (defs.containsKey(action)) {
                continue; // explicit default exists
            }
            int keyCode;
            do {
                keyCode = nextKey < 9 ? KEY_1 + nextKey
                        : DefaultKeybinds.KEY_F1 + (nextKey - 9);
                nextKey++;
            } while (used.contains(keyCode));
            used.add(keyCode);
            defs.put(action, new KeybindDef(action,
                    new Keybind(action, keyCode, Keybind.MOD_NONE_NAME),
                    "delta.ui.keybind." + action));
        }
    }

    private void addGizmoBinds() {
        add(GIZMO_NUDGE_LEFT, KEY_LEFT);
        add(GIZMO_NUDGE_RIGHT, KEY_RIGHT);
        add(GIZMO_NUDGE_UP, KEY_UP);
        add(GIZMO_NUDGE_DOWN, KEY_DOWN);
        add(GIZMO_NUDGE_PAGE_UP, KEY_PAGE_UP);
        add(GIZMO_NUDGE_PAGE_DOWN, KEY_PAGE_DOWN);
    }

    private void add(String action, int keyCode) {
        defs.put(action, new KeybindDef(action,
                new Keybind(action, keyCode, Keybind.MOD_NONE_NAME),
                "delta.ui.keybind." + action));
    }

    /** All definitions in registration order. */
    public List<KeybindDef> defs() {
        return List.copyOf(defs.values());
    }

    public KeybindDef def(String id) {
        KeybindDef def = defs.get(id);
        if (def == null) {
            throw new IllegalArgumentException("unknown keybind: " + id);
        }
        return def;
    }

    /** The default bindings as a map (conflict-detection input). */
    public Map<String, Keybind> defaults() {
        Map<String, Keybind> out = new LinkedHashMap<>();
        for (KeybindDef def : defs.values()) {
            out.put(def.id(), def.defaultBind());
        }
        return out;
    }

    /** Conflicts of the defaults against vanilla bindings. */
    public List<KeybindConflicts.Conflict> conflictsWithVanilla(
            Map<Integer, String> vanillaByCode) {
        return KeybindConflicts.detect(defaults(), vanillaByCode);
    }
}
