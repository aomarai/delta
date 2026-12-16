package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * §32.11 remap storage contract: overrides-only round trip, the default
 * table's shape, router mask expansion (Ctrl vs Cmd), and the
 * never-throws fallback for bad files.
 */
class KeybindCodecTest {

    @Test
    void emptyOverridesRoundTrip() {
        KeybindCodec.Result r = KeybindCodec.parse(KeybindCodec.serialize(Map.of()));
        assertFalse(r.fellBack(), r.reason());
        assertTrue(r.overrides().isEmpty());
    }

    @Test
    void overridesRoundTrip() {
        Map<String, Keybind> overrides = new LinkedHashMap<>();
        overrides.put(DefaultKeybinds.UNDO,
                new Keybind(DefaultKeybinds.UNDO, 88, Keybind.MOD_CONTROL_NAME));
        overrides.put(DefaultKeybinds.TOGGLE_EDITOR,
                new Keybind(DefaultKeybinds.TOGGLE_EDITOR, 71,
                        Keybind.MOD_NONE_NAME));
        KeybindCodec.Result r = KeybindCodec.parse(KeybindCodec.serialize(overrides));
        assertFalse(r.fellBack(), r.reason());
        assertEquals(overrides, r.overrides());
    }

    @Test
    void corruptJsonFallsBack() {
        KeybindCodec.Result r = KeybindCodec.parse("{oops");
        assertTrue(r.fellBack());
        assertTrue(r.overrides().isEmpty());
        assertTrue(r.reason().contains("not valid JSON"), r.reason());
    }

    @Test
    void unknownVersionFallsBack() {
        JsonObject doc = KeybindCodec.toDocument(Map.of());
        doc.addProperty("version", 2);
        KeybindCodec.Result r = KeybindCodec.fromDocument(doc);
        assertTrue(r.fellBack());
        assertTrue(r.reason().contains("unsupported version 2"), r.reason());
    }

    @Test
    void missingVersionFallsBack() {
        JsonObject doc = KeybindCodec.toDocument(Map.of());
        doc.remove("version");
        assertTrue(KeybindCodec.fromDocument(doc).fellBack());
    }

    @Test
    void unknownActionFallsBack() {
        Map<String, Keybind> overrides = Map.of(
                DefaultKeybinds.UNDO, new Keybind(DefaultKeybinds.UNDO, 88,
                        Keybind.MOD_CONTROL_NAME));
        JsonObject doc = KeybindCodec.toDocument(overrides);
        JsonObject binds = doc.getAsJsonObject("binds");
        JsonObject b = new JsonObject();
        b.addProperty("key", 65);
        b.addProperty("modifier", "NONE");
        binds.add("ui.nope", b);
        KeybindCodec.Result r = KeybindCodec.fromDocument(doc);
        assertTrue(r.fellBack());
        assertTrue(r.reason().contains("ui.nope"), r.reason());
    }

    @Test
    void badModifierFallsBack() {
        JsonObject doc = KeybindCodec.toDocument(Map.of());
        JsonObject binds = new JsonObject();
        JsonObject b = new JsonObject();
        b.addProperty("key", 65);
        b.addProperty("modifier", "SUPER"); // not in the vocabulary
        binds.add(DefaultKeybinds.UNDO, b);
        doc.add("binds", binds);
        KeybindCodec.Result r = KeybindCodec.fromDocument(doc);
        assertTrue(r.fellBack());
        assertTrue(r.reason().contains("modifier"), r.reason());
    }

    @Test
    void negativeKeyFallsBack() {
        JsonObject doc = KeybindCodec.toDocument(Map.of());
        JsonObject binds = new JsonObject();
        JsonObject b = new JsonObject();
        b.addProperty("key", -1);
        b.addProperty("modifier", "NONE");
        binds.add(DefaultKeybinds.UNDO, b);
        doc.add("binds", binds);
        assertTrue(KeybindCodec.fromDocument(doc).fellBack());
    }

    @Test
    void defaultTableIsSane() {
        // §32.11: every action registered, every binding valid, no
        // duplicate (code, modifier) inside the table.
        Map<String, Keybind> table = DefaultKeybinds.table();
        assertEquals(DefaultKeybinds.actions().size(), table.size());
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (Keybind b : table.values()) {
            assertEquals(b.action(), DefaultKeybinds.of(b.action()).action());
            assertTrue(keys.add(b.keyCode() + ":" + b.modifier()),
                    "duplicate binding " + b.keyCode() + ":" + b.modifier());
        }
    }

    @Test
    void effectiveMergesOverridesOverDefaults() {
        Map<String, Keybind> overrides = Map.of(
                DefaultKeybinds.COPY, new Keybind(DefaultKeybinds.COPY, 88,
                        Keybind.MOD_SHIFT_NAME));
        assertEquals(overrides.get(DefaultKeybinds.COPY),
                DefaultKeybinds.effective(DefaultKeybinds.COPY, overrides));
        assertEquals(DefaultKeybinds.of(DefaultKeybinds.PASTE),
                DefaultKeybinds.effective(DefaultKeybinds.PASTE, overrides));
        assertEquals(DefaultKeybinds.of(DefaultKeybinds.COPY),
                DefaultKeybinds.effective(DefaultKeybinds.COPY, null));
    }

    @Test
    void routerMasksExpandControlOrCommand() {
        // §32.11 macOS note: Ctrl→Cmd — one logical bind covers both bits.
        Keybind ccc = new Keybind("a", 90, Keybind.MOD_CONTROL_OR_COMMAND_NAME);
        assertEquals(List.of(Keybind.MOD_CONTROL, Keybind.MOD_SUPER), ccc.routerMasks());
        assertEquals(List.of(Keybind.MOD_NONE),
                new Keybind("b", 0, Keybind.MOD_NONE_NAME).routerMasks());
        assertEquals(List.of(Keybind.MOD_SHIFT),
                new Keybind("c", 0, Keybind.MOD_SHIFT_NAME).routerMasks());
        assertEquals(List.of(Keybind.MOD_ALT),
                new Keybind("d", 0, Keybind.MOD_ALT_NAME).routerMasks());
    }

    @Test
    void keybindValidationRejectsGarbage() {
        assertThrows(IllegalArgumentException.class, () -> new Keybind("", 0, "NONE"));
        assertThrows(IllegalArgumentException.class,
                () -> new Keybind("a", -5, Keybind.MOD_NONE_NAME));
        assertThrows(IllegalArgumentException.class,
                () -> new Keybind("a", 65, "HYPER"));
    }
}
