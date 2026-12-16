package com.aomarai.delta.client.ui.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.client.ui.layout.LayoutBox;
import com.aomarai.delta.client.ui.layout.LayoutNode;
import org.junit.jupiter.api.Test;

/**
 * Checkbox/switch (§32.15 widget set, §32.5 state list, §32.6 click
 * semantics, §32.13 keyboard activation): hover/press/drag-out rules
 * shared with ButtonWidget, silent setValue, fire-implies-flip.
 */
class ToggleWidgetTest {

    private static ToggleWidget toggle() {
        ToggleWidget t = new ToggleWidget("wireframes", "delta.options.wireframes",
                false);
        t.setBounds(new LayoutBox(LayoutNode.leaf(), 0, 0, 120, 20));
        return t;
    }

    @Test
    void constructionRejectsBadArgs() {
        assertThrows(IllegalArgumentException.class,
                () -> new ToggleWidget("", "k", false));
        assertThrows(IllegalArgumentException.class,
                () -> new ToggleWidget("a", null, false));
    }

    @Test
    void initialValueAndSilentMutation() {
        ToggleWidget on = new ToggleWidget("a", "k", true);
        assertTrue(on.value());
        on.toggle();
        assertFalse(on.value());
        on.setValue(true);
        assertTrue(on.value(), "setValue is silent — no action involved");
        on.setValue(false);
        assertFalse(on.value());
    }

    @Test
    void hoverTracksContainment() {
        ToggleWidget t = toggle();
        t.mouseMoved(10, 10);
        assertEquals(ButtonWidget.State.HOVER, t.state());
        t.mouseMoved(200, 10);
        assertEquals(ButtonWidget.State.DEFAULT, t.state());
    }

    @Test
    void pressInsideIsConsumed() {
        ToggleWidget t = toggle();
        assertTrue(t.mousePressed(10, 10));
        assertEquals(ButtonWidget.State.PRESSED, t.state());
    }

    @Test
    void pressOutsideIsNotConsumed() {
        ToggleWidget t = toggle();
        assertFalse(t.mousePressed(200, 10));
        assertEquals(ButtonWidget.State.DEFAULT, t.state());
    }

    @Test
    void releaseInsideFlipsAndFires() {
        ToggleWidget t = toggle();
        t.mousePressed(10, 10);
        assertEquals("wireframes", t.mouseReleased(10, 10));
        assertTrue(t.value(), "activation flips the value");
        assertEquals(ButtonWidget.State.HOVER, t.state());
    }

    @Test
    void dragOutCancelsWithoutFlipping() {
        ToggleWidget t = toggle();
        t.mousePressed(10, 10);
        assertNull(t.mouseReleased(500, 10));
        assertFalse(t.value(), "drag-out leaves the value alone");
        assertEquals(ButtonWidget.State.DEFAULT, t.state());
    }

    @Test
    void releaseWithoutPressDoesNothing() {
        ToggleWidget t = toggle();
        assertNull(t.mouseReleased(10, 10));
        assertFalse(t.value());
    }

    @Test
    void disabledWithReasonBlocksHoverAndFire() {
        ToggleWidget t = toggle();
        t.disable("locked by policy (§32.5)");
        assertEquals(ButtonWidget.State.DISABLED, t.state());
        assertEquals("locked by policy (§32.5)", t.disabledReason());
        assertFalse(t.mousePressed(10, 10));
        t.mouseMoved(10, 10);
        assertEquals(ButtonWidget.State.DISABLED, t.state(),
                "hover never stomps disabled");
        assertThrows(IllegalArgumentException.class, () -> t.disable(""));
        t.enable();
        assertTrue(t.isEnabled());
        assertEquals(ButtonWidget.State.DEFAULT, t.state());
        assertNull(t.disabledReason());
    }

    @Test
    void keyboardActivationFlipsAndFiresWhileFocused() {
        ToggleWidget t = toggle();
        assertNull(t.keyPressed(ButtonWidget.KEY_ENTER), "unfocused — inert");
        t.setFocused(true);
        assertEquals("wireframes", t.keyPressed(ButtonWidget.KEY_ENTER));
        assertTrue(t.value());
        assertEquals("wireframes", t.keyPressed(ButtonWidget.KEY_SPACE));
        assertFalse(t.value());
    }

    @Test
    void disabledToggleIgnoresKeys() {
        ToggleWidget t = toggle();
        t.setFocused(true);
        t.disable("locked");
        assertNull(t.keyPressed(ButtonWidget.KEY_ENTER));
        assertFalse(t.value());
    }
}
