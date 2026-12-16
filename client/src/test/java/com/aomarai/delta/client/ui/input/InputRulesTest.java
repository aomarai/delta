package com.aomarai.delta.client.ui.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The §32.15 mouse-capture rule table (§32.20 flags the viewport/UI
 * switch as "error-prone — needs early prototyping and clear rules"):
 * this IS the clear-rule artifact, tested headlessly. The companion
 * doc is {@code docs/ui-input-rules.md}.
 */
class InputRulesTest {

    @Test
    void viewportCapturesTheMouse() {
        assertTrue(InputRules.isMouseCaptured(Mode.VIEWPORT));
        assertFalse(InputRules.isMouseCaptured(Mode.UI));
    }

    @Test
    void openingAScreenAlwaysFreesTheCursor() {
        assertEquals(Mode.UI, InputRules.onScreenOpened(Mode.VIEWPORT));
        assertEquals(Mode.UI, InputRules.onScreenOpened(Mode.UI));
    }

    @Test
    void closingTheLastScreenRestoresViewport() {
        assertEquals(Mode.VIEWPORT, InputRules.onScreenClosed(Mode.UI, 0));
        assertEquals(Mode.UI, InputRules.onScreenClosed(Mode.UI, 1),
                "a screen stack below stays in UI mode");
    }

    @Test
    void missedClicksNeverFlipTheMode() {
        // Click-through to the viewport is a settings choice (UI1+),
        // never an implicit transition (§32.15 "clear rules for when
        // the cursor is released").
        assertEquals(Mode.UI, InputRules.onMissClick(Mode.UI));
        assertEquals(Mode.VIEWPORT, InputRules.onMissClick(Mode.VIEWPORT));
    }

    @Test
    void modeRoundTripIsStable() {
        Mode mode = Mode.VIEWPORT;
        mode = InputRules.onScreenOpened(mode);
        assertEquals(Mode.UI, mode);
        mode = InputRules.onMissClick(mode);
        mode = InputRules.onScreenClosed(mode, 0);
        assertEquals(Mode.VIEWPORT, mode);
    }
}
