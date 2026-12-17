package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * §32.4 menu bar contract: the seven menus, a shortcut token on every
 * row, and the §32.3/§32.5 disabled-with-reason pattern — unit-tested
 * against fake facts (server denial names the permission; unlanded
 * features name their milestone).
 */
class MenuModelTest {

    @Test
    void standardBarHasSevenMenusInOrder() {
        List<MenuModel.Menu> menus = MenuModel.standardMenus(MenuModel.ShellFacts.none());
        assertEquals(List.of("file", "edit", "select", "view", "operations",
                "window", "help"),
                menus.stream().map(MenuModel.Menu::id).toList());
    }

    @Test
    void everyItemShowsAShortcutToken() {
        // §32.4 "every menu item shows its shortcut" — the token is
        // never null/empty (em-dash when the row has no key), and rows
        // bound to a keybind carry the action id as their token.
        int keybindRows = 0;
        for (MenuModel.Item item : MenuModel.allItems(
                MenuModel.standardMenus(MenuModel.ShellFacts.none()))) {
            assertFalse(item.shortcut().isEmpty(), item.toString());
            if (item.shortcut().startsWith("ui.")) {
                keybindRows++;
            }
        }
        assertTrue(keybindRows >= 6, "expected keybind-backed rows, got " + keybindRows);
    }

    @Test
    void keybindRowsCarryTheirActionAsShortcutToken() {
        List<MenuModel.Menu> menus = MenuModel.standardMenus(MenuModel.ShellFacts.none());
        assertEquals(DefaultKeybinds.UNDO,
                MenuModel.find(menus, DefaultKeybinds.UNDO).orElseThrow().shortcut());
        assertEquals(DefaultKeybinds.TOGGLE_EDITOR,
                MenuModel.find(menus, "ui.exit_editor").orElseThrow().shortcut());
    }

    @Test
    void unlandedFeaturesAreDisabledWithMilestoneReasons() {
        List<MenuModel.Menu> menus = MenuModel.standardMenus(MenuModel.ShellFacts.none());
        // The ruler is the only Operations row still deferred (#151 scope).
        MenuModel.Item ruler = MenuModel.find(menus, "ui.op.ruler").orElseThrow();
        assertFalse(ruler.enabled());
        assertEquals(MenuModel.UNAVAILABLE_UI2, ruler.disabledReasonKey());
        // #162: the keybind editor landed with UI3a — the row is actionable.
        MenuModel.Item keybinds = MenuModel.find(menus, "ui.keybinds").orElseThrow();
        assertTrue(keybinds.enabled());
        assertNull(keybinds.disabledReasonKey());
        // #167 UI5b: the cheat sheet landed — the row is actionable.
        MenuModel.Item cheatSheet =
                MenuModel.find(menus, "ui.cheat_sheet").orElseThrow();
        assertTrue(cheatSheet.enabled());
        assertNull(cheatSheet.disabledReasonKey());
    }

    @Test
    void helpMenuRowsLandedWithUI5b() {
        // #167 UI5b (§32.9's help panel): the help-mode toggle, tour,
        // tips, cheat sheet and docs rows are all actionable, and the
        // help-mode row shows its live bind as the shortcut token.
        List<MenuModel.Menu> menus = MenuModel.standardMenus(MenuModel.ShellFacts.none());
        for (String action : List.of(DefaultKeybinds.HELP_MODE, "ui.tour",
                "ui.tips", "ui.cheat_sheet", "ui.docs")) {
            MenuModel.Item item = MenuModel.find(menus, action).orElseThrow();
            assertTrue(item.enabled(), item.toString());
            assertNull(item.disabledReasonKey());
        }
        assertEquals(DefaultKeybinds.HELP_MODE,
                MenuModel.find(menus, DefaultKeybinds.HELP_MODE).orElseThrow()
                        .shortcut());
    }

    @Test
    void landedOperationsRowsAreEnabled() {
        // UI2 (#151) landed fill/replace/move — the rows are actionable.
        List<MenuModel.Menu> menus = MenuModel.standardMenus(MenuModel.ShellFacts.none());
        for (String action : List.of("ui.op.fill", "ui.op.replace", "ui.op.move")) {
            MenuModel.Item item = MenuModel.find(menus, action).orElseThrow();
            assertTrue(item.enabled(), item.toString());
            assertNull(item.disabledReasonKey());
        }
    }

    @Test
    void serverDeniedRowUsesTheFactsReason() {
        // §32.3 pattern: server denial → disabled + reason tooltip.
        MenuModel.ShellFacts facts = new MenuModel.ShellFacts(
                Map.of("ui.op.fill", "delta.op_rejected.permission"));
        MenuModel.Item fill =
                MenuModel.find(MenuModel.standardMenus(facts), "ui.op.fill")
                        .orElseThrow();
        assertFalse(fill.enabled());
        assertEquals("delta.op_rejected.permission", fill.disabledReasonKey());
        // Sibling rows keep their default deferral reason.
        MenuModel.Item ruler =
                MenuModel.find(MenuModel.standardMenus(facts), "ui.op.ruler")
                        .orElseThrow();
        assertEquals(MenuModel.UNAVAILABLE_UI2, ruler.disabledReasonKey());
    }

    @Test
    void selectionModeRowsAreIndicatorsWithHoldHint() {
        List<MenuModel.Menu> menus = MenuModel.standardMenus(MenuModel.ShellFacts.none());
        MenuModel.Item add =
                MenuModel.allItems(menus).stream()
                        .filter(i -> "delta.ui.menu.select.add".equals(i.labelKey()))
                        .findFirst().orElseThrow();
        assertNull(add.actionId());
        assertFalse(add.enabled());
        assertEquals(MenuModel.HOLD_MODIFIER, add.disabledReasonKey());
        assertEquals("Shift", add.shortcut());
    }

    @Test
    void enabledRowsAreActionableAndPlain() {
        List<MenuModel.Menu> menus = MenuModel.standardMenus(MenuModel.ShellFacts.none());
        MenuModel.Item settings = MenuModel.find(menus, "ui.settings").orElseThrow();
        assertTrue(settings.enabled());
        assertNull(settings.disabledReasonKey());
        assertEquals("delta.ui.menu.settings", settings.labelKey());
    }

    @Test
    void separatorsAreIdentifiable() {
        long separators = MenuModel.allItems(
                MenuModel.standardMenus(MenuModel.ShellFacts.none())).stream()
                .filter(MenuModel.Item::isSeparator).count();
        assertTrue(separators >= 4, "expected hairlines between groups, got " + separators);
    }

    @Test
    void findWalksEveryMenu() {
        List<MenuModel.Menu> menus = MenuModel.standardMenus(MenuModel.ShellFacts.none());
        assertTrue(MenuModel.find(menus, "ui.preset.terrain").isPresent());
        assertTrue(MenuModel.find(menus, "ui.about").isPresent());
        assertTrue(MenuModel.find(menus, "ui.nope").isEmpty());
    }

    @Test
    void itemValidationRejectsBadRows() {
        assertThrows(IllegalArgumentException.class,
                () -> new MenuModel.Item("k", "—", "a", false, null));
        assertThrows(IllegalArgumentException.class,
                () -> new MenuModel.Item("k", "", "a", true, null));
        assertThrows(IllegalArgumentException.class, () -> new MenuModel.Section(null,
                List.of()));
    }
}
