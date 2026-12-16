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
 * The retained-mode widget seed (§32.15 widget set, §32.5 state list):
 * hover/press/release resolution, drag-out cancel, disabled-
 * with-reason, keyboard activation. Pure state machine — rendering is
 * the game-facing layer's job.
 */
class ButtonWidgetTest {

    private static ButtonWidget button() {
        ButtonWidget b = new ButtonWidget("fill", "Fill");
        b.setBounds(new LayoutBox(LayoutNode.leaf(), 0, 0, 50, 20));
        return b;
    }

    @Test
    void hoverTracksContainment() {
        ButtonWidget b = button();
        b.mouseMoved(10, 10);
        assertEquals(ButtonWidget.State.HOVER, b.state());
        b.mouseMoved(60, 10);
        assertEquals(ButtonWidget.State.DEFAULT, b.state());
    }

    @Test
    void pressInsideIsConsumed() {
        ButtonWidget b = button();
        assertTrue(b.mousePressed(10, 10));
        assertEquals(ButtonWidget.State.PRESSED, b.state());
    }

    @Test
    void pressOutsideIsNotConsumed() {
        ButtonWidget b = button();
        assertFalse(b.mousePressed(60, 10));
        assertEquals(ButtonWidget.State.DEFAULT, b.state());
    }

    @Test
    void releaseInsideFiresTheAction() {
        ButtonWidget b = button();
        b.mousePressed(10, 10);
        assertEquals("fill", b.mouseReleased(10, 10));
        assertEquals(ButtonWidget.State.HOVER, b.state());
    }

    @Test
    void dragOutCancelsThePress() {
        ButtonWidget b = button();
        b.mousePressed(10, 10);
        assertNull(b.mouseReleased(80, 10), "released outside — no action");
        assertEquals(ButtonWidget.State.DEFAULT, b.state());
    }

    @Test
    void releaseWithoutPressDoesNothing() {
        assertNull(button().mouseReleased(10, 10));
    }

    @Test
    void disabledWithReasonBlocksAndExplains() {
        ButtonWidget b = button();
        b.disable("selection required (§22.2)");
        assertEquals(ButtonWidget.State.DISABLED, b.state());
        assertEquals("selection required (§22.2)", b.disabledReason());
        assertFalse(b.mousePressed(10, 10));
        b.mouseMoved(10, 10);
        assertEquals(ButtonWidget.State.DISABLED, b.state(),
                "hover never stomps disabled");
        b.enable();
        assertTrue(b.isEnabled());
        assertEquals(ButtonWidget.State.DEFAULT, b.state());
        assertNull(b.disabledReason());
    }

    @Test
    void disableWithoutReasonIsRejected() {
        ButtonWidget b = button();
        assertThrows(IllegalArgumentException.class, () -> b.disable(""));
    }

    @Test
    void keyboardActivationWhileFocused() {
        ButtonWidget b = button();
        assertNull(b.keyPressed(ButtonWidget.KEY_ENTER), "not focused");
        b.setFocused(true);
        assertEquals("fill", b.keyPressed(ButtonWidget.KEY_ENTER));
        assertEquals("fill", b.keyPressed(ButtonWidget.KEY_SPACE));
        assertNull(b.keyPressed(65), "other keys don't activate");
        b.disable("busy");
        assertNull(b.keyPressed(ButtonWidget.KEY_ENTER), "disabled ignores keys");
    }

    @Test
    void constructionRequiresIdentity() {
        assertThrows(IllegalArgumentException.class,
                () -> new ButtonWidget("", "Fill"));
        assertThrows(IllegalArgumentException.class,
                () -> new ButtonWidget("fill", null));
    }
}
