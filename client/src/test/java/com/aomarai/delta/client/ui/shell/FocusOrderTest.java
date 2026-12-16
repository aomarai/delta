package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * §32.13 keyboard reachability: the Tab order is deterministic, wraps
 * at both ends, and panels never trap focus (§32.7) — the walk is
 * pure so the screen only has to draw the ring.
 */
class FocusOrderTest {

    @Test
    void nextWrapsFromLastToFirst() {
        FocusOrder order = new FocusOrder();
        order.add("rail");
        order.add("dock");
        order.add("hintbar");
        assertEquals("rail", order.next().orElseThrow());
        assertEquals("dock", order.next().orElseThrow());
        assertEquals("hintbar", order.next().orElseThrow());
        assertEquals("rail", order.next().orElseThrow(), "wrap forward");
    }

    @Test
    void prevWrapsFromFirstToLast() {
        FocusOrder order = new FocusOrder();
        order.add("a");
        order.add("b");
        order.add("c");
        assertEquals("c", order.prev().orElseThrow(), "wrap backward");
        assertEquals("b", order.prev().orElseThrow());
        assertEquals("a", order.prev().orElseThrow());
    }

    @Test
    void singleEntryOrderIsStable() {
        FocusOrder order = new FocusOrder();
        order.add("only");
        assertEquals("only", order.next().orElseThrow());
        assertEquals("only", order.prev().orElseThrow());
    }

    @Test
    void focusByIdMovesTheCursor() {
        FocusOrder order = new FocusOrder();
        order.add("a");
        order.add("b");
        assertEquals("b", order.focus("b").orElseThrow());
        assertEquals("b", order.current().orElseThrow());
        assertTrue(order.focus("nope").isEmpty());
    }

    @Test
    void nothingFocusedBeforeFirstPress() {
        FocusOrder order = new FocusOrder();
        order.add("a");
        assertTrue(order.current().isEmpty());
    }

    @Test
    void emptyOrderIsSafe() {
        FocusOrder order = new FocusOrder();
        assertTrue(order.next().isEmpty());
        assertTrue(order.prev().isEmpty());
        assertTrue(order.current().isEmpty());
        assertEquals(0, order.size());
    }

    @Test
    void removeClampsTheCursor() {
        FocusOrder order = new FocusOrder();
        order.add("a");
        order.add("b");
        order.add("c");
        order.next();
        order.next(); // cursor at "b"
        order.remove("c");
        order.remove("b"); // cursor was past the end
        assertEquals("a", order.current().orElseThrow());
        order.remove("a");
        assertEquals(0, order.size());
        assertTrue(order.current().isEmpty());
        assertTrue(order.next().isEmpty());
    }

    @Test
    void duplicatesAreIgnoredAndBadIdsRejected() {
        FocusOrder order = new FocusOrder();
        order.add("a");
        order.add("a");
        assertEquals(1, order.size());
        assertThrows(IllegalArgumentException.class, () -> order.add(null));
        assertThrows(IllegalArgumentException.class, () -> order.add(""));
        assertFalse(order.contains("b"));
    }

    @Test
    void clearResetsEverything() {
        FocusOrder order = new FocusOrder();
        order.add("a");
        order.next();
        order.clear();
        assertEquals(0, order.size());
        assertTrue(order.current().isEmpty());
    }
}
