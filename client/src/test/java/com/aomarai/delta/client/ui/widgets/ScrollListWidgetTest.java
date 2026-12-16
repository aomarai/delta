package com.aomarai.delta.client.ui.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.client.ui.layout.LayoutBox;
import com.aomarai.delta.client.ui.layout.LayoutNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Virtualized row list (§32.15 widget set, §32.13 scroll/keyboard):
 * scroll clamping, selection rules, row hit queries, press+release on
 * the same row, keyboard navigation with scroll-into-view.
 */
class ScrollListWidgetTest {

    private static ScrollListWidget list(int rowCount) {
        ScrollListWidget l = new ScrollListWidget("palette.open", 20, 40);
        l.setBounds(new LayoutBox(LayoutNode.leaf(), 0, 0, 100, 40));
        List<ScrollListWidget.Row> rows = new java.util.ArrayList<>();
        for (int i = 0; i < rowCount; i++) {
            rows.add(new ScrollListWidget.Row("row-" + i, "delta.label." + i));
        }
        l.setRows(rows);
        return l;
    }

    @Test
    void constructionRejectsBadArgs() {
        assertThrows(IllegalArgumentException.class,
                () -> new ScrollListWidget("", 20, 40));
        assertThrows(IllegalArgumentException.class,
                () -> new ScrollListWidget("a", 0, 40));
        assertThrows(IllegalArgumentException.class,
                () -> new ScrollListWidget("a", 20, 0));
    }

    @Test
    void rowRejectsBadIdentity() {
        assertThrows(IllegalArgumentException.class,
                () -> new ScrollListWidget.Row(null, "k"));
        assertThrows(IllegalArgumentException.class,
                () -> new ScrollListWidget.Row("", "k"));
        assertThrows(IllegalArgumentException.class,
                () -> new ScrollListWidget.Row("id", null));
    }

    @Test
    void setRowsResetsSelectionAndClampsScroll() {
        ScrollListWidget l = list(10); // max = 200 - 40 = 160
        l.setSelectedIndex(9);
        assertEquals(9, l.selectedIndex());
        l.scrollBy(100);
        assertEquals(100, l.scrollOffset());
        l.setRows(List.of(new ScrollListWidget.Row("only", "k")));
        assertEquals(-1, l.selectedIndex(), "selection resets");
        assertEquals(0, l.scrollOffset(), "scroll clamps to new max (0)");
        assertEquals(1, l.rows().size());
    }

    @Test
    void selectionClampsAndClears() {
        ScrollListWidget l = list(5);
        l.setSelectedIndex(99);
        assertEquals(4, l.selectedIndex());
        l.setSelectedIndex(-5);
        assertEquals(-1, l.selectedIndex(), "-1 clears");
        l.setSelectedIndex(2);
        assertEquals(2, l.selectedIndex());
    }

    @Test
    void scrollClampsToViewportMath() {
        ScrollListWidget shortList = list(1); // content fits
        assertEquals(0, shortList.maxScrollOffset());
        shortList.scrollBy(10);
        assertEquals(0, shortList.scrollOffset());
        ScrollListWidget l = list(10); // max = 160
        l.scrollBy(500);
        assertEquals(160, l.scrollOffset());
        l.scrollBy(-500);
        assertEquals(0, l.scrollOffset());
        l.scrollBy(50);
        l.scrollBy(-200);
        assertEquals(0, l.scrollOffset(), "never negative");
    }

    @Test
    void wheelScrollsThreeLinesPerNotch() {
        ScrollListWidget l = list(10);
        l.mouseScrolled(0, -1); // one notch down
        assertEquals(3, l.scrollOffset());
        l.mouseScrolled(0, 1); // back up
        assertEquals(0, l.scrollOffset());
    }

    @Test
    void rowHitQueriesAccountForScroll() {
        ScrollListWidget l = list(10);
        assertEquals("row-1", l.clickedRowId(50, 25));
        assertEquals("row-1", l.hoveredRowId(50, 25));
        l.scrollBy(20); // one row down
        assertEquals("row-2", l.clickedRowId(50, 25));
        assertNull(l.clickedRowId(50, 100), "outside bounds");
        assertNull(l.hoveredRowId(500, 5));
    }

    @Test
    void nullBoundsQueriesAreSafe() {
        ScrollListWidget l = new ScrollListWidget("a", 20, 40);
        l.setRows(List.of(new ScrollListWidget.Row("r", "k")));
        assertNull(l.bounds());
        assertNull(l.clickedRowId(10, 10));
        l.mouseMoved(10, 10);
        l.mousePressed(10, 10);
        assertNull(l.mouseReleased(10, 10));
        assertEquals(-1, l.selectedIndex(), "no bounds — no selection");
    }

    @Test
    void pressSelectsAndReleaseConfirmsSameRow() {
        ScrollListWidget l = list(5);
        l.mousePressed(50, 25);
        assertEquals(1, l.selectedIndex());
        assertEquals("palette.open", l.mouseReleased(50, 25));
        assertEquals(1, l.selectedIndex());
    }

    @Test
    void releaseOnDifferentRowDoesNotFire() {
        ScrollListWidget l = list(5);
        l.mousePressed(50, 25); // row 1
        assertNull(l.mouseReleased(50, 5), "released on row 0");
        assertEquals(1, l.selectedIndex(), "selection stays on pressed row");
    }

    @Test
    void pressOutsideThenReleaseFiresNothing() {
        ScrollListWidget l = list(5);
        l.mousePressed(500, 500);
        assertNull(l.mouseReleased(50, 25));
        assertNull(l.mouseReleased(50, 25), "second release — no press tracked");
    }

    @Test
    void keyboardNavigationClampsAndScrollsIntoView() {
        ScrollListWidget l = list(10);
        l.setFocused(true);
        assertNull(l.keyPressed(ScrollListWidget.KEY_DOWN));
        assertEquals(0, l.selectedIndex(), "DOWN from none selects first");
        for (int i = 0; i < 12; i++) {
            l.keyPressed(ScrollListWidget.KEY_DOWN);
        }
        assertEquals(9, l.selectedIndex(), "clamps at last row");
        assertEquals(160, l.scrollOffset(), "last row [180,200) fills viewport [160,200)");
        l.keyPressed(ScrollListWidget.KEY_UP);
        assertEquals(8, l.selectedIndex());
        l.setSelectedIndex(0);
        l.scrollBy(100);
        l.keyPressed(ScrollListWidget.KEY_UP);
        assertEquals(0, l.selectedIndex());
        assertEquals(0, l.scrollOffset(), "scroll-into-view pulls up");
    }

    @Test
    void enterFiresOnlyWithSelection() {
        ScrollListWidget l = list(5);
        l.setFocused(true);
        assertNull(l.keyPressed(ScrollListWidget.KEY_ENTER), "none selected");
        l.setSelectedIndex(3);
        assertEquals("palette.open", l.keyPressed(ScrollListWidget.KEY_ENTER));
    }

    @Test
    void unfocusedListIgnoresKeys() {
        ScrollListWidget l = list(5);
        assertNull(l.keyPressed(ScrollListWidget.KEY_DOWN));
        assertEquals(-1, l.selectedIndex());
        assertNull(l.keyPressed(ScrollListWidget.KEY_ENTER));
    }

    @Test
    void geometryAccessors() {
        ScrollListWidget l = list(10);
        assertEquals(2, l.visibleRowCount(), "40 / 20");
        assertEquals(20, l.rowHeight());
        assertEquals(40, l.viewportHeight());
        assertNull(l.rowAt(-1));
        assertNull(l.rowAt(10));
        assertEquals("row-0", l.rowAt(0).id());
        l.scrollBy(20);
        assertEquals(40, l.rowTopPx(3), "3*20 - 20");
        assertEquals(-20, l.rowTopPx(0), "scrolled off above");
        assertTrue(l.rows().get(0).label().startsWith("delta."));
    }
}
