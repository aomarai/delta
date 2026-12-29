package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The keybind registry (#230): definitions for every action, tool
 * binds generated from the fixed slot order, gizmo nudges, and
 * vanilla conflict detection.
 */
class KeybindRegistryTest {

    @Test
    void registryCoversDefaultsToolsAndGizmos() {
        KeybindRegistry registry = new KeybindRegistry();
        assertEquals(DefaultKeybinds.actions().size() + 33 - 5 + 6,
                registry.defs().size());
        assertTrue(registry.defs().stream()
                .anyMatch(d -> d.id().equals(KeybindRegistry.GIZMO_NUDGE_LEFT)));
        assertEquals(263, registry.def(KeybindRegistry.GIZMO_NUDGE_LEFT)
                .defaultBind().keyCode());
    }

    @Test
    void toolBindsAreDigitThenFunctionKeys() {
        KeybindRegistry registry = new KeybindRegistry();
        // Generated binds take free digits in slot order, then free F-keys.
        assertEquals(49, registry.def("ui.tool.shape").defaultBind().keyCode());
        assertEquals(50, registry.def("ui.tool.noise").defaultBind().keyCode());
        // F1 is help_mode's; the first generated F-key tool skips it.
        assertEquals(291, registry.def("ui.tool.model").defaultBind().keyCode());
    }

    @Test
    void conflictsDetectVanillaClashes() {
        KeybindRegistry registry = new KeybindRegistry();
        Map<Integer, String> vanilla = Map.of(49, "options.keyHotbar1");
        var conflicts = registry.conflictsWithVanilla(vanilla);
        assertTrue(conflicts.stream().anyMatch(c -> c.keyCode() == 49));
    }

    @Test
    void noInternalConflictsInDefaults() {
        KeybindRegistry registry = new KeybindRegistry();
        var conflicts = registry.conflictsWithVanilla(Map.of());
        assertTrue(conflicts.isEmpty(), "defaults must not clash internally: " + conflicts);
    }
}
