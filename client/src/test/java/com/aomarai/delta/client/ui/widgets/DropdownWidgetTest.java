package com.aomarai.delta.client.ui.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.client.ui.layout.LayoutBox;
import com.aomarai.delta.client.ui.layout.LayoutNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Combo select with popup (§32.15 widget set, §32.5 states, §32.13
 * keyboard): open/pick/close resolution, popup geometry, keyboard
 * navigation with clamping, ESC close-without-fire, disabled rules.
 */
class DropdownWidgetTest {

    private static DropdownWidget dropdown() {
        DropdownWidget d = new DropdownWidget("mode.select",
                List.of("delta.mode.select", "delta.mode.move", "delta.mode.scale"));
        d.setBounds(new LayoutBox(LayoutNode.leaf(), 0, 0, 100, 20));
        return d;
    }

    @Test
    void constructionRequiresIdentityAndOptions() {
        assertThrows(IllegalArgumentException.class,
                () -> new DropdownWidget("", List.of("k")));
        assertThrows(IllegalArgumentException.class,
                () -> new DropdownWidget("a", null));
        assertThrows(IllegalArgumentException.class,
                () -> new DropdownWidget("a", List.of()));
    }

    @Test
    void selectionDefaultsClampsAndReads() {
        DropdownWidget d = dropdown();
        assertEquals(0, d.selectedIndex());
        assertEquals("delta.mode.select", d.selected());
        assertEquals(3, d.optionCount());
        assertEquals(List.of("delta.mode.select", "delta.mode.move",
                "delta.mode.scale"), d.options());
        d.setSelectedIndex(99);
        assertEquals(2, d.selectedIndex());
        d.setSelectedIndex(-4);
        assertEquals(0, d.selectedIndex());
        assertEquals(20, d.rowHeightPx());
    }

    @Test
    void popupBoxesGeometryOnlyWhenOpen() {
        DropdownWidget d = dropdown();
        assertTrue(d.popupBoxes().isEmpty(), "closed — nothing to draw");
        d.setOpen(true);
        List<LayoutBox> boxes = d.popupBoxes();
        assertEquals(3, boxes.size());
        assertEquals(0, boxes.get(0).x());
        assertEquals(100, boxes.get(0).width(), "popup matches header width");
        assertEquals(20, boxes.get(0).y(), "starts at header bottom");
        assertEquals(40, boxes.get(1).y());
        assertEquals(60, boxes.get(2).y());
        d.setOpen(false);
        assertTrue(d.popupBoxes().isEmpty());
    }

    @Test
    void nullBoundsIsSafe() {
        DropdownWidget d = new DropdownWidget("a", List.of("k1", "k2"));
        assertNull(d.bounds());
        d.setOpen(true);
        assertTrue(d.popupBoxes().isEmpty(), "open but no bounds — empty");
        assertFalse(d.mousePressed(10, 10));
        assertNull(d.mouseReleased(10, 10), "no rows to hit — release closes");
        assertFalse(d.isOpen());
        d.setFocused(true);
        assertNull(d.keyPressed(DropdownWidget.KEY_ENTER), "ENTER re-opens");
        assertTrue(d.isOpen());
        assertTrue(d.popupBoxes().isEmpty());
    }

    @Test
    void pressAndReleaseToggleOpen() {
        DropdownWidget d = dropdown();
        assertTrue(d.mousePressed(50, 10), "press on header consumed");
        assertNull(d.mouseReleased(50, 10), "open is not an action");
        assertTrue(d.isOpen());
        assertTrue(d.mousePressed(50, 10), "header press consumed while open");
        assertNull(d.mouseReleased(50, 10), "toggle closed");
        assertFalse(d.isOpen());
    }

    @Test
    void pressOnClosedHeaderThenReleaseOutsideStaysClosed() {
        DropdownWidget d = dropdown();
        d.mousePressed(50, 10);
        assertNull(d.mouseReleased(500, 500));
        assertFalse(d.isOpen());
    }

    @Test
    void pickingAPopupRowSelectsClosesAndFires() {
        DropdownWidget d = dropdown();
        d.setOpen(true);
        // Row 2 box: y in [60, 80).
        assertTrue(d.mousePressed(50, 70));
        assertEquals("mode.select", d.mouseReleased(50, 70));
        assertEquals(2, d.selectedIndex());
        assertEquals("delta.mode.scale", d.selected());
        assertFalse(d.isOpen(), "pick closes the popup");
    }

    @Test
    void releaseOnDifferentRowClosesWithoutFiring() {
        DropdownWidget d = dropdown();
        d.setOpen(true);
        d.mousePressed(50, 70); // candidate row 2
        assertNull(d.mouseReleased(50, 10), "released on header");
        assertEquals(0, d.selectedIndex(), "selection untouched");
        assertFalse(d.isOpen());
    }

    @Test
    void clickOutsidePopupClosesWithoutFiring() {
        DropdownWidget d = dropdown();
        d.setOpen(true);
        assertNull(d.mouseReleased(900, 900));
        assertFalse(d.isOpen());
        assertEquals(0, d.selectedIndex());
    }

    @Test
    void disabledBlocksAllPointerAndKeys() {
        DropdownWidget d = dropdown();
        d.setFocused(true);
        d.disable("locked (§32.5)");
        assertEquals(ButtonWidget.State.DISABLED, d.state());
        assertEquals("locked (§32.5)", d.disabledReason());
        assertFalse(d.isEnabled());
        assertFalse(d.isOpen(), "disable closes an open popup");
        assertFalse(d.mousePressed(50, 10));
        assertNull(d.mouseReleased(50, 10));
        assertNull(d.keyPressed(DropdownWidget.KEY_ENTER));
        assertFalse(d.isOpen());
        d.mouseMoved(50, 10);
        assertEquals(ButtonWidget.State.DISABLED, d.state(),
                "hover never stomps disabled");
        assertThrows(IllegalArgumentException.class, () -> d.disable(""));
        d.enable();
        assertTrue(d.isEnabled());
        assertEquals(ButtonWidget.State.DEFAULT, d.state());
    }

    @Test
    void keyboardOpensTogglesAndNavigates() {
        DropdownWidget d = dropdown();
        assertNull(d.keyPressed(DropdownWidget.KEY_ENTER), "unfocused — inert");
        d.setFocused(true);
        d.keyPressed(DropdownWidget.KEY_SPACE);
        assertTrue(d.isOpen());
        d.keyPressed(DropdownWidget.KEY_DOWN);
        assertEquals(1, d.selectedIndex());
        d.keyPressed(DropdownWidget.KEY_DOWN);
        d.keyPressed(DropdownWidget.KEY_DOWN);
        assertEquals(2, d.selectedIndex(), "clamps at last option");
        d.keyPressed(DropdownWidget.KEY_UP);
        d.keyPressed(DropdownWidget.KEY_UP);
        d.keyPressed(DropdownWidget.KEY_UP);
        assertEquals(0, d.selectedIndex(), "clamps at first — never wraps");
        assertEquals("mode.select", d.keyPressed(DropdownWidget.KEY_ENTER));
        assertFalse(d.isOpen());
    }

    @Test
    void enterWhenOpenFiresActionId() {
        DropdownWidget d = dropdown();
        d.setFocused(true);
        d.keyPressed(DropdownWidget.KEY_ENTER);
        assertTrue(d.isOpen());
        d.keyPressed(DropdownWidget.KEY_DOWN);
        assertEquals("mode.select", d.keyPressed(DropdownWidget.KEY_ENTER));
        assertEquals(1, d.selectedIndex());
        assertFalse(d.isOpen());
    }

    @Test
    void escapeClosesWithoutFiring() {
        DropdownWidget d = dropdown();
        d.setFocused(true);
        d.keyPressed(DropdownWidget.KEY_ENTER);
        assertTrue(d.isOpen());
        assertNull(d.keyPressed(DropdownWidget.KEY_ESCAPE));
        assertFalse(d.isOpen());
        assertEquals(0, d.selectedIndex());
    }

    @Test
    void unhandledKeysChangeNothing() {
        DropdownWidget d = dropdown();
        d.setFocused(true);
        assertNull(d.keyPressed(65), "'A' while closed — ignored");
        assertFalse(d.isOpen());
        d.keyPressed(DropdownWidget.KEY_ENTER);
        assertNull(d.keyPressed(65));
        assertTrue(d.isOpen(), "unhandled key leaves popup open");
    }

    @Test
    void hoverTracksHeaderContainment() {
        DropdownWidget d = dropdown();
        d.mouseMoved(50, 10);
        assertEquals(ButtonWidget.State.HOVER, d.state());
        d.mouseMoved(500, 500);
        assertEquals(ButtonWidget.State.DEFAULT, d.state());
    }
}
