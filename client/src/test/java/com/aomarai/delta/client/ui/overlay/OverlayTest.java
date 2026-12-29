package com.aomarai.delta.client.ui.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The overlay registry and activation gate (#229).
 */
class OverlayTest {

    @Test
    void registryStartsWithDefaultsOpen() {
        WindowRegistry registry = new WindowRegistry();
        assertTrue(registry.isOpen(WindowType.TOOLS));
        assertTrue(registry.isOpen(WindowType.PALETTE));
        assertFalse(registry.isOpen(WindowType.SETTINGS));
        assertEquals(29, WindowType.values().length);
    }

    @Test
    void focusBringsWindowToFront() {
        WindowRegistry registry = new WindowRegistry();
        registry.focus(WindowType.TOOLS);
        assertEquals(WindowType.TOOLS, registry.focused());
        registry.open(WindowType.SETTINGS);
        assertEquals(WindowType.SETTINGS, registry.focused());
        registry.close(WindowType.SETTINGS);
        assertFalse(registry.isOpen(WindowType.SETTINGS));
    }

    @Test
    void dockAssignmentRoundTrips() {
        WindowRegistry registry = new WindowRegistry();
        assertEquals(Dock.RIGHT, registry.dockOf(WindowType.SETTINGS));
        registry.setDock(WindowType.SETTINGS, Dock.FREE);
        assertEquals(Dock.FREE, registry.dockOf(WindowType.SETTINGS));
    }

    @Test
    void activationRequiresAllFourConditions() {
        assertTrue(EditorOverlay.shouldActivate(true, true, true, true));
        assertFalse(EditorOverlay.shouldActivate(false, true, true, true));
        assertFalse(EditorOverlay.shouldActivate(true, false, true, true));
        assertFalse(EditorOverlay.shouldActivate(true, true, false, true));
        assertFalse(EditorOverlay.shouldActivate(true, true, true, false));
    }

    @Test
    void hotbarOverrideTracksActivation() {
        EditorOverlay overlay = new EditorOverlay();
        assertFalse(overlay.hotbarOverride());
        overlay.activate();
        assertTrue(overlay.hotbarOverride());
        overlay.deactivate();
        assertFalse(overlay.hotbarOverride());
    }
}
