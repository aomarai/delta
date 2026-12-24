package com.aomarai.delta.client.ui.shell;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The §32.11 default keybind table — "defaults below are proposals to
 * be validated in testing and checked against vanilla and popular mods
 * for conflicts". Pure data: GLFW key codes (hardcoded, GLFW-3-stable —
 * org.lwjgl.glfw is not on the client classpath) + NeoForge KeyModifier
 * names. {@link KeybindConflicts} runs this table against the vanilla
 * bindings; the keybind EDITOR (remap UI) is UI3 — UI1 ships the table,
 * the remap storage ({@link KeybindCodec}) and conflict detection.
 *
 * <p>Wiring status: every action below is registered by the shell
 * layer; the undo/clipboard actions resolve to real behavior (UI2
 * #151 — redo stays a status until M9, §22.2), the palette action
 * opens the command palette (#163 UI3b) and the quick-menu action
 * arms the hold quick menu (#164 UI3c) — the binds themselves are
 * real (remappable, conflict-checked, context-scoped) from day one.
 */
public final class DefaultKeybinds {

    // GLFW key codes (ASCII letters are their own GLFW codes).
    public static final int KEY_B = 66;
    public static final int KEY_C = 67;
    public static final int KEY_D = 68;
    public static final int KEY_F = 70;
    public static final int KEY_J = 74;
    public static final int KEY_K = 75;
    public static final int KEY_M = 77;
    public static final int KEY_R = 82;
    public static final int KEY_S = 83;
    public static final int KEY_V = 86;
    public static final int KEY_X = 88;
    public static final int KEY_Y = 89;
    public static final int KEY_Z = 90;
    public static final int KEY_ENTER = 257;
    public static final int KEY_DELETE = 261;
    public static final int KEY_LEFT_ALT = 342;
    public static final int KEY_RIGHT_SHIFT = 344;
    /** GLFW F1 — the help-mode key (#167); vanilla binds no F-keys. */
    public static final int KEY_F1 = 290;

    /** Action ids, registration order. */
    public static final String TOGGLE_EDITOR = "ui.toggle_editor";
    public static final String UNDO = "ui.undo";
    public static final String REDO = "ui.redo";
    public static final String COPY = "ui.copy";
    public static final String CUT = "ui.cut";
    public static final String PASTE = "ui.paste";
    public static final String DESELECT = "ui.deselect";
    public static final String DELETE = "ui.delete";
    public static final String CONFIRM = "ui.confirm";
    public static final String AXIS_LOCK_X = "ui.axis_lock_x";
    public static final String AXIS_LOCK_Y = "ui.axis_lock_y";
    public static final String AXIS_LOCK_Z = "ui.axis_lock_z";
    public static final String PALETTE = "ui.palette";
    public static final String QUICK_MENU = "ui.quick_menu";
    public static final String TOOL_SELECT = "ui.tool.select";
    public static final String TOOL_FILL = "ui.tool.fill";
    public static final String TOOL_BRUSH = "ui.tool.brush";
    public static final String TOOL_REPLACE = "ui.tool.replace";
    public static final String TOOL_MOVE = "ui.tool.move";
    /** Help mode (#167 UI5b): hover explanations for every control. */
    public static final String HELP_MODE = "ui.help_mode";

    private static final Map<String, Keybind> TABLE = build();

    private DefaultKeybinds() {}

    private static Map<String, Keybind> build() {
        Map<String, Keybind> m = new LinkedHashMap<>();
        m.put(TOGGLE_EDITOR, new Keybind(TOGGLE_EDITOR, KEY_RIGHT_SHIFT,
                Keybind.MOD_NONE_NAME));
        m.put(UNDO, new Keybind(UNDO, KEY_Z, Keybind.MOD_CONTROL_OR_COMMAND_NAME));
        m.put(REDO, new Keybind(REDO, KEY_Y, Keybind.MOD_CONTROL_OR_COMMAND_NAME));
        m.put(COPY, new Keybind(COPY, KEY_C, Keybind.MOD_CONTROL_OR_COMMAND_NAME));
        m.put(CUT, new Keybind(CUT, KEY_X, Keybind.MOD_CONTROL_OR_COMMAND_NAME));
        m.put(PASTE, new Keybind(PASTE, KEY_V, Keybind.MOD_CONTROL_OR_COMMAND_NAME));
        m.put(DESELECT, new Keybind(DESELECT, KEY_D, Keybind.MOD_CONTROL_OR_COMMAND_NAME));
        m.put(DELETE, new Keybind(DELETE, KEY_DELETE, Keybind.MOD_NONE_NAME));
        m.put(CONFIRM, new Keybind(CONFIRM, KEY_ENTER, Keybind.MOD_NONE_NAME));
        m.put(AXIS_LOCK_X, new Keybind(AXIS_LOCK_X, KEY_X, Keybind.MOD_NONE_NAME));
        m.put(AXIS_LOCK_Y, new Keybind(AXIS_LOCK_Y, KEY_Y, Keybind.MOD_NONE_NAME));
        m.put(AXIS_LOCK_Z, new Keybind(AXIS_LOCK_Z, KEY_Z, Keybind.MOD_NONE_NAME));
        m.put(PALETTE, new Keybind(PALETTE, KEY_K, Keybind.MOD_CONTROL_OR_COMMAND_NAME));
        // #164 UI3c: the hold-to-open quick menu (§32.3 :4064-4066 "the
        // hold-to-open quick menu is the left Alt key"). Bare Alt, no
        // modifiers — the hold gesture IS the key, and §32.13 :4587-4588
        // bars chords that cannot be remapped.
        m.put(QUICK_MENU, new Keybind(QUICK_MENU, KEY_LEFT_ALT, Keybind.MOD_NONE_NAME));
        // #167 UI5b: help mode — bare F1 (§32.9 item 4 "help mode
        // explains every control in plain language"). Vanilla binds no
        // F-keys, so the conflict scan stays clean.
        m.put(HELP_MODE, new Keybind(HELP_MODE, KEY_F1, Keybind.MOD_NONE_NAME));
        m.put(TOOL_SELECT, new Keybind(TOOL_SELECT, KEY_S, Keybind.MOD_NONE_NAME));
        m.put(TOOL_FILL, new Keybind(TOOL_FILL, KEY_F, Keybind.MOD_NONE_NAME));
        m.put(TOOL_BRUSH, new Keybind(TOOL_BRUSH, KEY_B, Keybind.MOD_NONE_NAME));
        m.put(TOOL_REPLACE, new Keybind(TOOL_REPLACE, KEY_R, Keybind.MOD_NONE_NAME));
        m.put(TOOL_MOVE, new Keybind(TOOL_MOVE, KEY_M, Keybind.MOD_NONE_NAME));
        return m;
    }

    /** The default binding for {@code action}; throws when unknown. */
    public static Keybind of(String action) {
        Keybind b = TABLE.get(action);
        if (b == null) {
            throw new IllegalArgumentException("no default keybind for '" + action + "'");
        }
        return b;
    }

    /** All defaults in registration order (conflict detection input). */
    public static Map<String, Keybind> table() {
        return TABLE;
    }

    /** Action ids in registration order. */
    public static List<String> actions() {
        return List.copyOf(TABLE.keySet());
    }

    /**
     * Resolve the effective binding for {@code action}: the user's
     * override when present, the default otherwise (§32.11 remap
     * storage is overrides-only — defaults live in code).
     */
    public static Keybind effective(String action, Map<String, Keybind> overrides) {
        Keybind o = overrides == null ? null : overrides.get(action);
        return o != null ? o : of(action);
    }
}
