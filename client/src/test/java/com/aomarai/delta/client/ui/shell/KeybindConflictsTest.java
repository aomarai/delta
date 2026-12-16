package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * §32.11 conflict detection: "defaults ... checked against vanilla and
 * popular mods for conflicts" — delta-internal duplicate bindings and
 * code clashes against the harvested vanilla map, reported not rebound.
 */
class KeybindConflictsTest {

    @Test
    void cleanTableAgainstEmptyVanillaIsClean() {
        List<KeybindConflicts.Conflict> conflicts =
                KeybindConflicts.detect(DefaultKeybinds.table(), Map.of());
        assertTrue(conflicts.isEmpty(), conflicts.toString());
    }

    @Test
    void vanillaClashIsReported() {
        // F is vanilla's offhand-swap key in 1.21 — the detection must
        // surface the fill tool's binding rather than silently eating it.
        Map<Integer, String> vanilla = Map.of(70, "options.keySwapOffhand");
        List<KeybindConflicts.Conflict> conflicts =
                KeybindConflicts.detect(DefaultKeybinds.table(), vanilla);
        assertEquals(1, conflicts.size(), conflicts.toString());
        KeybindConflicts.Conflict c = conflicts.get(0);
        assertEquals(DefaultKeybinds.TOOL_FILL, c.action());
        assertEquals(70, c.keyCode());
        assertEquals("vanilla:options.keySwapOffhand", c.other());
    }

    @Test
    void multipleVanillaClashesAllReported() {
        Map<Integer, String> vanilla = Map.of(
                70, "options.keySwapOffhand",
                67, "options.someModKey");
        List<KeybindConflicts.Conflict> conflicts =
                KeybindConflicts.detect(DefaultKeybinds.table(), vanilla);
        assertEquals(2, conflicts.size(), conflicts.toString());
    }

    @Test
    void deltaInternalDuplicateIsReported() {
        Map<String, Keybind> delta = new LinkedHashMap<>();
        delta.put("a", new Keybind("a", 65, Keybind.MOD_NONE_NAME));
        delta.put("b", new Keybind("b", 65, Keybind.MOD_NONE_NAME));
        delta.put("c", new Keybind("c", 66, Keybind.MOD_NONE_NAME));
        List<KeybindConflicts.Conflict> conflicts =
                KeybindConflicts.detect(delta, Map.of());
        // a and b clash with each other; c is clean.
        assertEquals(2, conflicts.size(), conflicts.toString());
        for (KeybindConflicts.Conflict c : conflicts) {
            assertTrue(c.other().startsWith("delta:"), c.other());
            assertTrue(c.other().contains("a") && c.other().contains("b"), c.other());
        }
    }

    @Test
    void sameCodeDifferentModifierIsNotInternalConflict() {
        Map<String, Keybind> delta = new LinkedHashMap<>();
        delta.put("a", new Keybind("a", 65, Keybind.MOD_NONE_NAME));
        delta.put("b", new Keybind("b", 65, Keybind.MOD_CONTROL_NAME));
        assertTrue(KeybindConflicts.detect(delta, Map.of()).isEmpty());
    }

    @Test
    void defaultTableHasNoInternalConflicts() {
        // The shipped table must be router-registrable as-is.
        List<KeybindConflicts.Conflict> conflicts =
                KeybindConflicts.detect(DefaultKeybinds.table(), Map.of());
        assertTrue(conflicts.isEmpty(), conflicts.toString());
    }
}
