package com.aomarai.delta.client.ui.shell;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The tool rail registry (§32.4 "icon buttons grouped by category with
 * small separators; the active tool is highlighted; hover shows name,
 * shortcut and a one-line description"). UI1 ships the STUB tools the
 * exit criterion names ("navigable shell with stub tools"): selecting
 * one updates the session, the hint bar and the settings-dock title —
 * the tool BEHAVIOR is UI2 (#151).
 *
 * <p>History entries (undo/redo) ride the rail too (§32.6 "undo, redo
 * and history are always one key away") — same ToolDef shape, their
 * shortcutAction points at the keybind table.
 */
public final class ShellTools {

    /**
     * One rail entry. {@code shortcutAction} is the keybind action that
     * selects/triggers it ({@link DefaultKeybinds} ids) or null when it
     * has no key. All text is translation keys (§32.14).
     */
    public record ToolDef(String id, String labelKey, String descriptionKey,
            String icon, String shortcutAction, String category) {

        public ToolDef {
            if (id == null || id.isEmpty()) {
                throw new IllegalArgumentException("tool id");
            }
            if (labelKey == null || labelKey.isEmpty()
                    || descriptionKey == null || descriptionKey.isEmpty()) {
                throw new IllegalArgumentException("tool text keys");
            }
            if (icon == null || icon.isEmpty()) {
                throw new IllegalArgumentException("tool icon");
            }
            if (category == null || category.isEmpty()) {
                throw new IllegalArgumentException("tool category");
            }
        }
    }

    /** Categories in rail order (§32.4 grouping, small separators). */
    public static final String CAT_SELECTION = "selection";
    public static final String CAT_EDIT = "edit";
    public static final String CAT_HISTORY = "history";

    private static final List<ToolDef> TOOLS = List.of(
            new ToolDef("select", "delta.ui.tool.select", "delta.ui.tool.select.desc",
                    "select", DefaultKeybinds.TOOL_SELECT, CAT_SELECTION),
            new ToolDef("fill", "delta.ui.tool.fill", "delta.ui.tool.fill.desc",
                    "fill", DefaultKeybinds.TOOL_FILL, CAT_EDIT),
            new ToolDef("brush", "delta.ui.tool.brush", "delta.ui.tool.brush.desc",
                    "brush", DefaultKeybinds.TOOL_BRUSH, CAT_EDIT),
            new ToolDef("replace", "delta.ui.tool.replace", "delta.ui.tool.replace.desc",
                    "replace", DefaultKeybinds.TOOL_REPLACE, CAT_EDIT),
            new ToolDef("move", "delta.ui.tool.move", "delta.ui.tool.move.desc",
                    "move", DefaultKeybinds.TOOL_MOVE, CAT_EDIT),
            new ToolDef("undo", "delta.ui.tool.undo", "delta.ui.tool.undo.desc",
                    "undo", DefaultKeybinds.UNDO, CAT_HISTORY),
            new ToolDef("redo", "delta.ui.tool.redo", "delta.ui.tool.redo.desc",
                    "redo", DefaultKeybinds.REDO, CAT_HISTORY));

    private ShellTools() {}

    /** The rail entries in display order. */
    public static List<ToolDef> all() {
        return TOOLS;
    }

    /** The tool with this id, or empty. */
    public static Optional<ToolDef> byId(String id) {
        for (ToolDef t : TOOLS) {
            if (t.id().equals(id)) {
                return Optional.of(t);
            }
        }
        return Optional.empty();
    }

    /** Categories present in {@code tools}, in rail order. */
    public static List<String> categoriesIn(List<ToolDef> tools) {
        Map<String, Boolean> seen = new LinkedHashMap<>();
        for (ToolDef t : TOOLS) {
            seen.put(t.category(), true);
        }
        List<String> out = new ArrayList<>();
        for (ToolDef t : tools) {
            if (seen.remove(t.category()) != null) {
                out.add(t.category());
            }
        }
        return out;
    }

    /** The entries of one category, in rail order. */
    public static List<ToolDef> inCategory(String category) {
        List<ToolDef> out = new ArrayList<>();
        for (ToolDef t : TOOLS) {
            if (t.category().equals(category)) {
                out.add(t);
            }
        }
        return out;
    }

    /** The rail entry whose shortcutAction is {@code action}, or null. */
    public static ToolDef byShortcutAction(String action) {
        for (ToolDef t : TOOLS) {
            if (t.shortcutAction() != null && t.shortcutAction().equals(action)) {
                return t;
            }
        }
        return null;
    }
}
