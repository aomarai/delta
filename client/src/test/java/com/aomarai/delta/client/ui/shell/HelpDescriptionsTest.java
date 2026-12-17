package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The help-mode table audit (#167 UI5b, §32.9 item 4 "help mode
 * explains every control in plain language"): every enabled menu row,
 * every rail tool, every dock panel and every modal control has a
 * description key; unknown ids resolve to null. The §32.9 item-2
 * "no wall-of-text" audit passes by construction — every description
 * is one tooltip-sized line, and the tool entries REUSE the existing
 * translated .desc keys (no second copy of content).
 *
 * <p>Pure: no MC bootstrap (the unit-test rule). The lang keys
 * themselves are proven by the capture lanes and the §32.9 audit.
 */
class HelpDescriptionsTest {

    @Test
    void everyEnabledMenuRowHasADescription() {
        for (MenuModel.Item item : MenuModel.allItems(
                MenuModel.standardMenus(MenuModel.ShellFacts.none()))) {
            if (item.actionId() != null && !item.isSeparator() && item.enabled()) {
                String key = HelpDescriptions.keyFor("menu:" + item.actionId());
                assertTrue(key != null && key.startsWith("delta.ui.help.menu."),
                        "missing description for " + item.actionId() + ": " + key);
            }
        }
    }

    @Test
    void everyToolDescriptionReusesItsExistingDescKey() {
        for (ShellTools.ToolDef tool : ShellTools.all()) {
            assertEquals(tool.descriptionKey(),
                    HelpDescriptions.keyFor("tool:" + tool.id()),
                    "tool " + tool.id() + " must map to its existing .desc key");
        }
    }

    @Test
    void everyPanelHasADescription() {
        List<String> panels = List.of(
                LayoutPresets.PANEL_TOOL_SETTINGS, LayoutPresets.PANEL_BLOCK_PALETTE,
                LayoutPresets.PANEL_SELECTION_INFO, LayoutPresets.PANEL_HISTORY,
                LayoutPresets.PANEL_JOBS, LayoutPresets.PANEL_BLUEPRINTS,
                LayoutPresets.PANEL_LAYERS, LayoutPresets.PANEL_HEIGHTMAP);
        for (String panel : panels) {
            String key = HelpDescriptions.keyFor("panel:" + panel);
            assertTrue(key != null && key.startsWith("delta.ui.help.panel."),
                    "missing description for panel " + panel + ": " + key);
        }
    }

    @Test
    void modalControlsHaveDescriptions() {
        List<String> controls = List.of("chip:progress", "chip:editor_link",
                "ob:skip", "ob:back", "ob:next", "confirm:commit",
                "confirm:cancel", "control:rail_toggle");
        for (String id : controls) {
            String key = HelpDescriptions.keyFor(id);
            assertTrue(key != null && key.startsWith("delta.ui.help."),
                    "missing description for " + id + ": " + key);
        }
    }

    @Test
    void unknownIdsResolveToNull() {
        assertNull(HelpDescriptions.keyFor("menu:ui.nope"));
        assertNull(HelpDescriptions.keyFor("tool:nope"));
        assertNull(HelpDescriptions.keyFor("panel:nope"));
        assertNull(HelpDescriptions.keyFor(null));
    }
}
