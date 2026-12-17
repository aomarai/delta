package com.aomarai.delta.client.ui.shell;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The one table behind help mode's hover explanations (#167 UI5b,
 * §32.9 item 4 "help mode explains every control in plain language"):
 * control id → description lang key (§22.7 — every player-facing
 * string is a key, translated, never hardcoded).
 *
 * <p>Control ids are the strings {@code EditorShellScreen} hit-tests
 * in its single render path ({@code drawHelpTooltip}), topmost first:
 * <ul>
 *   <li>{@code menu:<actionId>} — every actionable menu row;</li>
 *   <li>{@code tool:<id>} — the rail tools, mapping to the tools'
 *       EXISTING {@code delta.ui.tool.<id>.desc} keys (one table, no
 *       second copy of already-translated content — the #166
 *       convention);</li>
 *   <li>{@code panel:<id>} — the dock panel headers, stub panels
 *       included (the key exists before the body does — #166
 *       recorded the blueprint stub);</li>
 *   <li>{@code chip:progress}, {@code chip:editor_link};</li>
 *   <li>{@code ob:skip|back|next}, {@code confirm:commit|cancel};</li>
 *   <li>{@code control:rail_toggle}.</li>
 * </ul>
 *
 * <p>The rail tool rows and builder strip slots ALSO carry their own
 * always-on hover tooltips from #149/#165 (name + shortcut + desc /
 * label + denial reason) — a superset of the table entry — so help
 * mode routes every OTHER control through this table and one draw
 * path, and never double-tooltips those two surfaces.
 *
 * <p>Pure (zero MC imports), unit-tested: {@code HelpDescriptionsTest}
 * audits the enumeration — every enabled menu row, every tool, every
 * panel has a key; unknown ids resolve to null. The §32.9 item-2
 * "no wall-of-text" audit passes by construction: every description
 * is ONE tooltip-sized line.
 */
public final class HelpDescriptions {

    private static final Map<String, String> TABLE = build();

    private HelpDescriptions() {
    }

    /** The description key of a control id; null when unknown. */
    public static String keyFor(String controlId) {
        return controlId == null ? null : TABLE.get(controlId);
    }

    private static Map<String, String> build() {
        Map<String, String> table = new LinkedHashMap<>();
        // Every actionable menu row of the standard bar (separators
        // and indicator rows carry no action id; deferred rows are
        // disabled and explain themselves via their reason key).
        for (MenuModel.Item item
                : MenuModel.allItems(MenuModel.standardMenus(MenuModel.ShellFacts.none()))) {
            if (item.actionId() != null && !item.isSeparator()) {
                table.put("menu:" + item.actionId(), helpKey("menu", item.actionId()));
            }
        }
        // The rail tools reuse their EXISTING .desc keys (§32.9 item
        // 2: already translated, already one hint-bar line).
        for (ShellTools.ToolDef tool : ShellTools.all()) {
            table.put("tool:" + tool.id(), tool.descriptionKey());
        }
        // The dock panel headers — all eight, stub panels included.
        List<String> panels = List.of(
                LayoutPresets.PANEL_TOOL_SETTINGS, LayoutPresets.PANEL_BLOCK_PALETTE,
                LayoutPresets.PANEL_SELECTION_INFO, LayoutPresets.PANEL_HISTORY,
                LayoutPresets.PANEL_JOBS, LayoutPresets.PANEL_BLUEPRINTS,
                LayoutPresets.PANEL_LAYERS, LayoutPresets.PANEL_HEIGHTMAP);
        for (String panel : panels) {
            table.put("panel:" + panel, helpKey("panel", panel));
        }
        table.put("chip:progress", "delta.ui.help.chip.progress");
        table.put("chip:editor_link", "delta.ui.help.chip.editor_link");
        table.put("ob:skip", "delta.ui.help.ob.skip");
        table.put("ob:back", "delta.ui.help.ob.back");
        table.put("ob:next", "delta.ui.help.ob.next");
        table.put("confirm:commit", "delta.ui.help.confirm.commit");
        table.put("confirm:cancel", "delta.ui.help.confirm.cancel");
        table.put("control:rail_toggle", "delta.ui.help.control.rail_toggle");
        return Map.copyOf(table);
    }

    /**
     * The key convention: {@code delta.ui.help.<group>.<slug>} with
     * the {@code ui.} prefix stripped and dots normalised
     * ({@code ui.op.fill} → {@code delta.ui.help.menu.op_fill}).
     */
    private static String helpKey(String group, String id) {
        String slug = id.startsWith("ui.") ? id.substring(3) : id;
        return "delta.ui.help." + group + "." + slug.replace('.', '_');
    }
}
