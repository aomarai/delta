package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Pure keybind-editor model (#162 UI3a, §32.3 :4490-4496): table
 * shape and labels, the search filter, the press-to-capture state
 * machine with the §32.11 commit policy (delta-internal clashes are
 * refused, vanilla clashes warn but commit, a captured default removes
 * the override), per-key/reset-all, and the §32.16 export/import
 * round trip. MC-free by construction — the screen injects the
 * vanilla harvest.
 */
class KeybindEditorModelTest {

    private static KeybindEditorModel fresh() {
        return new KeybindEditorModel(Map.of(), Map.of());
    }

    @Test
    void entriesCoverTheDefaultTableInOrder() {
        KeybindEditorModel model = fresh();
        List<KeybindEditorModel.Entry> entries = model.entries();
        assertEquals(20, entries.size());
        assertEquals(DefaultKeybinds.actions(), entries.stream()
                .map(KeybindEditorModel.Entry::actionId).toList());
        // §32.3 :4491 — every row carries its label + category key.
        KeybindEditorModel.Entry fill = entries.stream()
                .filter(e -> e.actionId().equals(DefaultKeybinds.TOOL_FILL))
                .findFirst().orElseThrow();
        assertEquals("delta.ui.keybind.tool_fill", fill.labelKey());
        assertEquals("delta.ui.keybind.cat.tools", fill.categoryKey());
        assertEquals(DefaultKeybinds.of(DefaultKeybinds.TOOL_FILL),
                fill.effective());
        assertFalse(fill.overridden());
        assertTrue(fill.conflicts().isEmpty());
        // #164: the quick menu's row — label key + category wiring.
        KeybindEditorModel.Entry quickMenu = entries.stream()
                .filter(e -> e.actionId().equals(DefaultKeybinds.QUICK_MENU))
                .findFirst().orElseThrow();
        assertEquals("delta.ui.keybind.quick_menu", quickMenu.labelKey());
        assertEquals("delta.ui.keybind.cat.tools", quickMenu.categoryKey());
        // #167: help mode — the "other" category, the live F1 bind.
        KeybindEditorModel.Entry helpMode = entries.stream()
                .filter(e -> e.actionId().equals(DefaultKeybinds.HELP_MODE))
                .findFirst().orElseThrow();
        assertEquals("delta.ui.keybind.help_mode", helpMode.labelKey());
        assertEquals("delta.ui.keybind.cat.other", helpMode.categoryKey());
        assertEquals(DefaultKeybinds.KEY_F1, helpMode.effective().keyCode());
    }

    @Test
    void searchFiltersOnActionIdAndLabelKey() {
        KeybindEditorModel model = fresh();
        model.setSearch("tool");
        // tool.select/fill/brush/replace/move — the only "tool" rows.
        assertEquals(5, model.filtered().size());
        model.setSearch("UNDO"); // case-insensitive on the action id
        assertEquals(List.of(DefaultKeybinds.UNDO), model.filtered().stream()
                .map(KeybindEditorModel.Entry::actionId).toList());
        model.setSearch("nope");
        assertTrue(model.filtered().isEmpty());
        model.setSearch(null);
        assertEquals(20, model.filtered().size());
    }

    @Test
    void captureCommitsARepresentableBind() {
        KeybindEditorModel model = fresh();
        assertTrue(model.startCapture(DefaultKeybinds.COPY));
        assertEquals(DefaultKeybinds.COPY, model.capturing());
        // G+Ctrl — free code, one modifier family.
        assertEquals(KeybindEditorModel.CaptureOutcome.COMMITTED,
                model.capture(71, Keybind.MOD_CONTROL));
        assertEquals(new Keybind(DefaultKeybinds.COPY, 71,
                Keybind.MOD_CONTROL_OR_COMMAND_NAME),
                model.overrides().get(DefaultKeybinds.COPY));
        assertNull(model.capturing());
        assertEquals(KeybindEditorModel.CaptureOutcome.COMMITTED,
                model.lastOutcome());
        assertTrue(model.lastOutcomeClashes().isEmpty());
        // The entry cache invalidated: the row now shows the override.
        KeybindEditorModel.Entry copy = model.entries().stream()
                .filter(e -> e.actionId().equals(DefaultKeybinds.COPY))
                .findFirst().orElseThrow();
        assertTrue(copy.overridden());
        assertEquals(71, copy.effective().keyCode());
    }

    @Test
    void capturingTheDefaultRemovesTheOverride() {
        KeybindEditorModel model = new KeybindEditorModel(
                Map.of(DefaultKeybinds.COPY, new Keybind(DefaultKeybinds.COPY,
                        71, Keybind.MOD_CONTROL_OR_COMMAND_NAME)),
                Map.of());
        assertTrue(model.startCapture(DefaultKeybinds.COPY));
        // C+Ctrl IS the default — §32.11 overrides-only: the override
        // must vanish, not be stored as a redundant copy.
        assertEquals(KeybindEditorModel.CaptureOutcome.COMMITTED,
                model.capture(67, Keybind.MOD_CONTROL));
        assertFalse(model.overrides().containsKey(DefaultKeybinds.COPY));
    }

    @Test
    void deltaInternalClashIsRefusedNotStored() {
        KeybindEditorModel model = fresh();
        assertTrue(model.startCapture(DefaultKeybinds.COPY));
        // B+NONE is TOOL_BRUSH's default — the router would refuse the
        // second registration, so the capture is refused (retry stays
        // open) and the clashing action is named.
        assertEquals(KeybindEditorModel.CaptureOutcome.REJECTED_CLASH,
                model.capture(66, 0));
        assertEquals(List.of(DefaultKeybinds.TOOL_BRUSH),
                model.lastOutcomeClashes());
        assertFalse(model.overrides().containsKey(DefaultKeybinds.COPY));
        assertEquals(DefaultKeybinds.COPY, model.capturing());
        // PASTE→F+NONE lands on the Fill default the same way.
        assertTrue(model.cancelCapture());
        assertTrue(model.startCapture(DefaultKeybinds.PASTE));
        assertEquals(KeybindEditorModel.CaptureOutcome.REJECTED_CLASH,
                model.capture(70, 0));
        assertEquals(List.of(DefaultKeybinds.TOOL_FILL),
                model.lastOutcomeClashes());
    }

    @Test
    void multiModifierPressIsNotAKey() {
        KeybindEditorModel model = fresh();
        assertTrue(model.startCapture(DefaultKeybinds.UNDO));
        // Shift+Ctrl: the wire format carries ONE modifier name.
        assertEquals(KeybindEditorModel.CaptureOutcome.NOT_A_KEY,
                model.capture(90, Keybind.MOD_SHIFT | Keybind.MOD_CONTROL));
        assertEquals(DefaultKeybinds.UNDO, model.capturing()); // retry
        // Ctrl|Super folds to CONTROL_OR_COMMAND — representable.
        assertEquals(KeybindEditorModel.CaptureOutcome.COMMITTED,
                model.capture(74, Keybind.MOD_CONTROL | Keybind.MOD_SUPER));
        assertEquals(Keybind.MOD_CONTROL_OR_COMMAND_NAME,
                model.overrides().get(DefaultKeybinds.UNDO).modifier());
    }

    @Test
    void modifierNameForMapsTheWireNames() {
        assertEquals(Keybind.MOD_NONE_NAME,
                KeybindEditorModel.modifierNameFor(0));
        assertEquals(Keybind.MOD_SHIFT_NAME,
                KeybindEditorModel.modifierNameFor(Keybind.MOD_SHIFT));
        assertEquals(Keybind.MOD_ALT_NAME,
                KeybindEditorModel.modifierNameFor(Keybind.MOD_ALT));
        assertEquals(Keybind.MOD_CONTROL_OR_COMMAND_NAME,
                KeybindEditorModel.modifierNameFor(Keybind.MOD_CONTROL));
        assertEquals(Keybind.MOD_CONTROL_OR_COMMAND_NAME,
                KeybindEditorModel.modifierNameFor(Keybind.MOD_SUPER));
        // Two modifier families: unrepresentable.
        assertNull(KeybindEditorModel.modifierNameFor(
                Keybind.MOD_SHIFT | Keybind.MOD_ALT));
        assertNull(KeybindEditorModel.modifierNameFor(
                Keybind.MOD_CONTROL | Keybind.MOD_ALT));
    }

    @Test
    void collidesMatchesTheRouterSemantics() {
        Keybind noneA = new Keybind("ui.a", 65, Keybind.MOD_NONE_NAME);
        Keybind noneB = new Keybind("ui.b", 65, Keybind.MOD_NONE_NAME);
        assertTrue(KeybindEditorModel.collides(noneA, noneB));
        // Same code, disjoint mask families: the router takes both.
        Keybind shift = new Keybind("ui.c", 65, Keybind.MOD_SHIFT_NAME);
        assertFalse(KeybindEditorModel.collides(noneA, shift));
        // Ctrl and Ctrl/Cmd share the Ctrl mask bit.
        Keybind ctrl = new Keybind("ui.d", 65, Keybind.MOD_CONTROL_NAME);
        Keybind coc = new Keybind("ui.e", 65,
                Keybind.MOD_CONTROL_OR_COMMAND_NAME);
        assertTrue(KeybindEditorModel.collides(ctrl, coc));
        // Different codes never collide.
        assertFalse(KeybindEditorModel.collides(noneA,
                new Keybind("ui.f", 66, Keybind.MOD_NONE_NAME)));
    }

    @Test
    void resetAndResetAllReturnToDefaults() {
        KeybindEditorModel model = new KeybindEditorModel(
                Map.of(DefaultKeybinds.COPY, new Keybind(DefaultKeybinds.COPY,
                        71, Keybind.MOD_CONTROL_OR_COMMAND_NAME),
                        DefaultKeybinds.UNDO, new Keybind(DefaultKeybinds.UNDO,
                        74, Keybind.MOD_ALT_NAME)),
                Map.of());
        model.reset(DefaultKeybinds.COPY);
        assertFalse(model.overrides().containsKey(DefaultKeybinds.COPY));
        assertTrue(model.overrides().containsKey(DefaultKeybinds.UNDO));
        model.resetAll();
        assertTrue(model.overrides().isEmpty());
        // The cache invalidated: every row shows its default again.
        KeybindEditorModel.Entry undo = model.entries().stream()
                .filter(e -> e.actionId().equals(DefaultKeybinds.UNDO))
                .findFirst().orElseThrow();
        assertEquals(DefaultKeybinds.of(DefaultKeybinds.UNDO),
                undo.effective());
        assertFalse(undo.overridden());
    }

    @Test
    void exportImportRoundTrip() {
        KeybindEditorModel model = new KeybindEditorModel(
                Map.of(DefaultKeybinds.PASTE, new Keybind(DefaultKeybinds.PASTE,
                        86, Keybind.MOD_ALT_NAME)),
                Map.of());
        KeybindCodec.Result r =
                KeybindEditorModel.parseImport(model.exportJson());
        assertFalse(r.fellBack(), r.reason());
        assertEquals(model.overrides(), r.overrides());
        // §32.16: the codec never throws — an unknown action falls the
        // whole document back, which the screen then REJECTS.
        KeybindCodec.Result bad = KeybindEditorModel.parseImport(
                "{\"version\":1,\"binds\":{\"ui.nope\":"
                        + "{\"key\":65,\"modifier\":\"NONE\"}}}");
        assertTrue(bad.fellBack());
    }

    @Test
    void hasInternalClashSeesWhatTheRouterRefuses() {
        Map<String, Keybind> clean = Map.of(DefaultKeybinds.COPY,
                new Keybind(DefaultKeybinds.COPY, 71,
                        Keybind.MOD_CONTROL_OR_COMMAND_NAME));
        assertFalse(KeybindEditorModel.hasInternalClash(clean));
        // Two actions on the same (code, modifier name): the router
        // would refuse the second registration.
        Map<String, Keybind> clashing = new LinkedHashMap<>();
        clashing.put(DefaultKeybinds.PASTE, new Keybind(DefaultKeybinds.PASTE,
                70, Keybind.MOD_NONE_NAME));
        clashing.put(DefaultKeybinds.TOOL_FILL,
                DefaultKeybinds.of(DefaultKeybinds.TOOL_FILL));
        assertTrue(KeybindEditorModel.hasInternalClash(clashing));
        // Same code, different families: both registrations dispatch.
        Map<String, Keybind> distinct = new LinkedHashMap<>();
        distinct.put(DefaultKeybinds.CUT, new Keybind(DefaultKeybinds.CUT,
                88, Keybind.MOD_CONTROL_NAME));
        distinct.put(DefaultKeybinds.AXIS_LOCK_X,
                DefaultKeybinds.of(DefaultKeybinds.AXIS_LOCK_X));
        assertFalse(KeybindEditorModel.hasInternalClash(distinct));
    }

    @Test
    void vanillaClashesWarnButNeverBlock() {
        Map<Integer, String> vanilla = Map.of(
                70, "options.keySwapOffhand",
                71, "options.keyForward");
        KeybindEditorModel model = new KeybindEditorModel(Map.of(), vanilla);
        assertEquals(vanilla, model.vanillaByCode());
        // The Fill default (F) carries the conservative code-level
        // warning — reported, never refused (§32.3 context-scoped).
        List<String> fillConflicts = model.entries().stream()
                .filter(e -> e.actionId().equals(DefaultKeybinds.TOOL_FILL))
                .findFirst().orElseThrow().conflicts();
        assertEquals(List.of("vanilla:options.keySwapOffhand"), fillConflicts);
        // A capture onto a vanilla-only code still COMMITS.
        assertTrue(model.startCapture(DefaultKeybinds.CONFIRM));
        assertEquals(KeybindEditorModel.CaptureOutcome.COMMITTED,
                model.capture(71, 0));
        assertEquals(new Keybind(DefaultKeybinds.CONFIRM, 71,
                Keybind.MOD_NONE_NAME), model.overrides().get(DefaultKeybinds.CONFIRM));
    }

    @Test
    void mouseButtonPressesAreRepresentable() {
        KeybindEditorModel model = fresh();
        // GLFW mouse buttons live at codes 0..7 — disjoint from every
        // key code, so a mouse bind never collides with a key bind.
        assertTrue(model.startCapture(DefaultKeybinds.COPY));
        assertEquals(KeybindEditorModel.CaptureOutcome.COMMITTED,
                model.capture(2, 0)); // middle button, no modifier
        assertEquals(new Keybind(DefaultKeybinds.COPY, 2,
                Keybind.MOD_NONE_NAME), model.overrides().get(DefaultKeybinds.COPY));
        // The same mouse button on another action IS refused.
        assertTrue(model.startCapture(DefaultKeybinds.PASTE));
        assertEquals(KeybindEditorModel.CaptureOutcome.REJECTED_CLASH,
                model.capture(2, 0));
        assertEquals(List.of(DefaultKeybinds.COPY), model.lastOutcomeClashes());
        // Mouse codes never collide with key codes.
        assertFalse(KeybindEditorModel.collides(new Keybind("ui.a", 2,
                Keybind.MOD_NONE_NAME),
                new Keybind("ui.b", 32, Keybind.MOD_NONE_NAME)));
    }

    @Test
    void captureGuardsUnknownActionAndIdleState() {
        KeybindEditorModel model = fresh();
        assertFalse(model.startCapture("ui.nope"));
        assertNull(model.capturing());
        assertEquals(KeybindEditorModel.CaptureOutcome.IDLE,
                model.capture(65, 0));
        assertFalse(model.cancelCapture());
        assertTrue(model.startCapture(DefaultKeybinds.UNDO));
        assertTrue(model.cancelCapture());
        assertNull(model.capturing());
    }

    @Test
    void entryCacheIsStableUntilTheOverrideSetChanges() {
        KeybindEditorModel model = fresh();
        List<KeybindEditorModel.Entry> before = model.entries();
        // L74: the draw path reuses the cache — no rebuild per frame.
        assertTrue(before == model.entries());
        assertTrue(model.startCapture(DefaultKeybinds.PASTE));
        assertEquals(KeybindEditorModel.CaptureOutcome.COMMITTED,
                model.capture(86, Keybind.MOD_SHIFT)); // V+Shift — free
        assertFalse(before == model.entries());
        KeybindEditorModel.Entry paste = model.entries().stream()
                .filter(e -> e.actionId().equals(DefaultKeybinds.PASTE))
                .findFirst().orElseThrow();
        assertTrue(paste.overridden());
    }

    @Test
    void labelKeyOfFlattensTheIds() {
        assertEquals("delta.ui.keybind.tool_fill",
                KeybindEditorModel.labelKeyOf("ui.tool.fill"));
        assertEquals("delta.ui.keybind.axis_lock_x",
                KeybindEditorModel.labelKeyOf("ui.axis_lock_x"));
        assertEquals("delta.ui.keybind.undo",
                KeybindEditorModel.labelKeyOf("ui.undo"));
    }
}
