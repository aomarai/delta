package com.aomarai.delta.client.ui.shell;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The top-bar menu model (§32.4 "File/Edit/Select/View/Operations/
 * Window/Help menus — every menu item shows its shortcut"). Pure data:
 * translation keys for labels, a shortcut token per item, and the
 * §32.3/§32.5 disabled-with-reason pattern driven by {@link ShellFacts}
 * — "if the server denies a feature, the corresponding control is shown
 * disabled with a tooltip explaining why and what permission is
 * needed".
 *
 * <p>Shortcut tokens are resolved by the game-facing layer: a token
 * starting with {@code ui.} is a keybind action id (rendered as its
 * effective binding's key name, §32.11 remaps included); any other
 * token renders verbatim ({@code Shift}, {@code —} for "no key").
 * Every item carries a non-null token — the §32.4 rule.
 *
 * <p>{@code actionId == null} marks a non-actionable row: indicator
 * rows (selection modes — the modifier is held, not clicked) and
 * separators. Both render disabled with their reason key (§32.11 "no
 * hidden gestures").
 *
 * <p>Rows whose feature has not landed yet (the Operations ruler — no
 * milestone owns it, #151 scope; the cheat sheet — UI5b #167) are
 * disabled with the §32.5 disabled-with-reason pattern by default; the
 * keybind editor row landed with UI3a (#162).
 * {@link ShellFacts} can override the reason — e.g. a server denial
 * names the permission needed instead. That pattern is unit-tested
 * against fake facts. The fill/replace/move operations rows landed
 * with UI2 (#151).
 */
public final class MenuModel {

    /** One menu row. {@code shortcut} is never null (§32.4). */
    public record Item(String labelKey, String shortcut, String actionId,
            boolean enabled, String disabledReasonKey) {

        public Item {
            if (labelKey == null || labelKey.isEmpty()) {
                throw new IllegalArgumentException("menu item label key");
            }
            if (shortcut == null || shortcut.isEmpty()) {
                throw new IllegalArgumentException("menu item shortcut token");
            }
            if (!enabled && (disabledReasonKey == null || disabledReasonKey.isEmpty())) {
                throw new IllegalArgumentException(
                        "disabled menu item needs a reason key (§32.5)");
            }
        }

        /** The separator pseudo-row (§32.4 hairline between groups). */
        public boolean isSeparator() {
            return SEPARATOR_LABEL.equals(labelKey);
        }
    }

    /** A titled group of rows; {@code titleKey == null} = untitled list. */
    public record Section(String titleKey, List<Item> items) {
        public Section {
            items = List.copyOf(items);
            if (items.isEmpty()) {
                throw new IllegalArgumentException("section needs items");
            }
        }
    }

    /** One top-bar menu. */
    public record Menu(String id, String labelKey, List<Section> sections) {
        public Menu {
            sections = List.copyOf(sections);
            if (id == null || id.isEmpty() || labelKey == null || labelKey.isEmpty()) {
                throw new IllegalArgumentException("menu id/label");
            }
            if (sections.isEmpty()) {
                throw new IllegalArgumentException("menu needs sections");
            }
        }
    }

    /**
     * The facts controls are built against (§32.3 server denial; UI1
     * also uses it for feature gating). actionId → reason key; an
     * entry disables the row and names the reason, overriding the
     * default deferral reason.
     */
    public record ShellFacts(Map<String, String> deniedReasons) {
        public ShellFacts {
            deniedReasons = Map.copyOf(deniedReasons);
        }

        public static ShellFacts none() {
            return new ShellFacts(Map.of());
        }

        public boolean denied(String actionId) {
            return actionId != null && deniedReasons.containsKey(actionId);
        }

        public String reasonKey(String actionId) {
            return actionId == null ? null : deniedReasons.get(actionId);
        }
    }

    /** The reason key for rows whose feature has not landed yet. */
    public static final String UNAVAILABLE_UI2 = "delta.ui.menu.unavailable_ui2";
    /** Indicator rows (selection modes): the modifier is held, not clicked. */
    public static final String HOLD_MODIFIER = "delta.ui.menu.hold_modifier";
    /** The separator row's label key (rendered as a hairline, never clicked). */
    public static final String SEPARATOR_LABEL = "delta.ui.menu.separator";
    /** Rows with no keybinding render the em-dash token. */
    public static final String NO_SHORTCUT = "—";

    /** Operations rows: fill/replace/move landed with UI2 (#151); the
     * ruler has no tool in any milestone yet (§151 scope names it out). */
    private static final Set<String> DEFERRED_UI2 = Set.of("ui.op.ruler");

    private MenuModel() {}

    /**
     * The standard menu bar, built against {@code facts}. Row order and
     * shortcuts follow §32.4/§32.11.
     */
    public static List<Menu> standardMenus(ShellFacts facts) {
        List<Menu> menus = new ArrayList<>();
        menus.add(new Menu("file", "delta.ui.menu.file", List.of(
                new Section(null, List.of(
                        row("delta.ui.menu.settings", "ui.settings", facts),
                        row("delta.ui.menu.reset_layout", "ui.reset_layout", facts),
                        row("delta.ui.menu.export_layout", "ui.export_layout", facts),
                        row("delta.ui.menu.import_layout", "ui.import_layout", facts),
                        separator(),
                        row("delta.ui.menu.exit_editor", DefaultKeybinds.TOGGLE_EDITOR,
                                "ui.exit_editor", facts))))));
        menus.add(new Menu("edit", "delta.ui.menu.edit", List.of(
                new Section(null, List.of(
                        row("delta.ui.menu.undo", DefaultKeybinds.UNDO,
                                DefaultKeybinds.UNDO, facts),
                        row("delta.ui.menu.redo", DefaultKeybinds.REDO,
                                DefaultKeybinds.REDO, facts),
                        separator(),
                        row("delta.ui.menu.copy", DefaultKeybinds.COPY,
                                DefaultKeybinds.COPY, facts),
                        row("delta.ui.menu.cut", DefaultKeybinds.CUT,
                                DefaultKeybinds.CUT, facts),
                        row("delta.ui.menu.paste", DefaultKeybinds.PASTE,
                                DefaultKeybinds.PASTE, facts),
                        separator(),
                        row("delta.ui.menu.delete_selection", DefaultKeybinds.DELETE,
                                DefaultKeybinds.DELETE, facts))))));
        menus.add(new Menu("select", "delta.ui.menu.select", List.of(
                new Section(null, List.of(
                        row("delta.ui.menu.deselect", DefaultKeybinds.DESELECT,
                                DefaultKeybinds.DESELECT, facts),
                        separator(),
                        indicator("delta.ui.menu.select.add", "Shift"),
                        indicator("delta.ui.menu.select.subtract", "Ctrl"),
                        indicator("delta.ui.menu.select.intersect", "Shift+Ctrl"))))));
        menus.add(new Menu("view", "delta.ui.menu.view", List.of(
                new Section(null, List.of(
                        row("delta.ui.menu.cycle_theme", "ui.cycle_theme", facts),
                        row("delta.ui.menu.toggle_hud", "ui.toggle_hud", facts),
                        row("delta.ui.menu.reduce_motion", "ui.reduce_motion", facts))))));
        menus.add(new Menu("operations", "delta.ui.menu.operations", List.of(
                new Section(null, List.of(
                        row("delta.ui.menu.op_fill", "ui.op.fill", facts),
                        row("delta.ui.menu.op_replace", "ui.op.replace", facts),
                        row("delta.ui.menu.op_move", "ui.op.move", facts),
                        row("delta.ui.menu.op_ruler", "ui.op.ruler", facts))))));
        menus.add(new Menu("window", "delta.ui.menu.window", List.of(
                new Section("delta.ui.menu.presets", List.of(
                        row("delta.ui.menu.preset_simple", "ui.preset.simple", facts),
                        row("delta.ui.menu.preset_build", "ui.preset.build", facts),
                        row("delta.ui.menu.preset_terrain", "ui.preset.terrain", facts),
                        row("delta.ui.menu.preset_minimal", "ui.preset.minimal",
                                facts))),
                new Section(null, List.of(
                        separator(),
                        row("delta.ui.menu.reset_layout_window", "ui.reset_layout",
                                facts),
                        row("delta.ui.menu.toggle_rail", "ui.toggle_rail", facts))))));
        menus.add(new Menu("help", "delta.ui.menu.help", List.of(
                new Section(null, List.of(
                        row("delta.ui.menu.about", "ui.about", facts),
                        row("delta.ui.menu.keybinds", "ui.keybinds", facts),
                        // #167 UI5b (§32.9's help panel): the help-mode
                        // toggle (shortcut = the live F1 bind), the tour
                        // replay, the tip list, the cheat sheet (now
                        // landed — UI5b lifts UI3a's deferral) and the
                        // docs link.
                        row("delta.ui.menu.help_mode", DefaultKeybinds.HELP_MODE,
                                DefaultKeybinds.HELP_MODE, facts),
                        row("delta.ui.menu.tour", "ui.tour", facts),
                        row("delta.ui.menu.tips", "ui.tips", facts),
                        row("delta.ui.menu.cheat_sheet", "ui.cheat_sheet", facts),
                        row("delta.ui.menu.docs", "ui.docs", facts))))));
        return List.copyOf(menus);
    }

    /** Locate one item by action id across all menus (first match). */
    public static Optional<Item> find(List<Menu> menus, String actionId) {
        for (Menu m : menus) {
            for (Section s : m.sections()) {
                for (Item i : s.items()) {
                    if (actionId.equals(i.actionId())) {
                        return Optional.of(i);
                    }
                }
            }
        }
        return Optional.empty();
    }

    /** All items in menu order (walk tests, rendering). */
    public static List<Item> allItems(List<Menu> menus) {
        List<Item> out = new ArrayList<>();
        for (Menu m : menus) {
            for (Section s : m.sections()) {
                out.addAll(s.items());
            }
        }
        return out;
    }

    private static Item row(String labelKey, String actionId, ShellFacts facts) {
        return row(labelKey, NO_SHORTCUT, actionId, facts);
    }

    private static Item row(String labelKey, String shortcut, String actionId,
            ShellFacts facts) {
        if (facts.denied(actionId)) {
            return new Item(labelKey, shortcut, actionId, false,
                    facts.reasonKey(actionId));
        }
        if (DEFERRED_UI2.contains(actionId)) {
            return new Item(labelKey, shortcut, actionId, false, UNAVAILABLE_UI2);
        }
        return new Item(labelKey, shortcut, actionId, true, null);
    }

    /** An indicator row: disabled, reason = "hold the modifier". */
    private static Item indicator(String labelKey, String shortcut) {
        return new Item(labelKey, shortcut, null, false, HOLD_MODIFIER);
    }

    /** A separator row: disabled, no action, hairline rendering. */
    private static Item separator() {
        return new Item(SEPARATOR_LABEL, NO_SHORTCUT, null, false, SEPARATOR_LABEL);
    }
}
