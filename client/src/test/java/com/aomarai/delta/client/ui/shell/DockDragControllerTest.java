package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.client.ui.dock.DockNode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * §32.7 docking contract: visible drop zones, detach-to-floating with
 * tree surgery that keeps the arrangement well-formed, floater move/
 * collapse, and re-dock — edge wrap or center tabify.
 */
class DockDragControllerTest {

    private static final DockNode A = new DockNode.Panel("a");
    private static final DockNode B = new DockNode.Panel("b");
    private static final DockNode C = new DockNode.Panel("c");

    // ---- zoneAt (§32.7 visible drop targets) ----

    @Test
    void zoneAtFindsTheFiveZones() {
        assertEquals(Optional.of(DockDragController.Zone.CENTER),
                DockDragController.zoneAt(0, 0, 200, 200, 100, 100));
        assertEquals(Optional.of(DockDragController.Zone.LEFT),
                DockDragController.zoneAt(0, 0, 200, 200, 5, 100));
        assertEquals(Optional.of(DockDragController.Zone.RIGHT),
                DockDragController.zoneAt(0, 0, 200, 200, 199, 100));
        assertEquals(Optional.of(DockDragController.Zone.TOP),
                DockDragController.zoneAt(0, 0, 200, 200, 100, 5));
        assertEquals(Optional.of(DockDragController.Zone.BOTTOM),
                DockDragController.zoneAt(0, 0, 200, 200, 100, 199));
    }

    @Test
    void zoneAtPrefersHorizontalEdgesInCorners() {
        assertEquals(Optional.of(DockDragController.Zone.LEFT),
                DockDragController.zoneAt(0, 0, 200, 200, 5, 5));
        assertEquals(Optional.of(DockDragController.Zone.RIGHT),
                DockDragController.zoneAt(0, 0, 200, 200, 199, 199));
    }

    @Test
    void zoneAtOutsideTheDockIsEmpty() {
        assertTrue(DockDragController.zoneAt(0, 0, 200, 200, -1, 100).isEmpty());
        assertTrue(DockDragController.zoneAt(0, 0, 200, 200, 100, 200).isEmpty());
    }

    // ---- detach (§32.7 floating windows) ----

    @Test
    void detachFromSplitCollapsesTheParent() {
        DockNode tree = new DockNode.Split(DockNode.Split.Orientation.HORIZONTAL, 0.5, A, B);
        Optional<DockDragController.Detached> d =
                DockDragController.detach(tree, "a", 30, 40);
        assertTrue(d.isPresent());
        assertEquals(B, d.get().tree());
        assertEquals(A, d.get().floating().content());
        assertEquals(30, d.get().floating().x());
        assertEquals(FloatingWindow.DEFAULT_W, d.get().floating().w());
        assertFalse(d.get().floating().collapsed());
    }

    @Test
    void detachClampsNegativePosition() {
        Optional<DockDragController.Detached> d =
                DockDragController.detach(A, "a", -10, -20);
        assertEquals(0, d.orElseThrow().floating().x());
        assertEquals(0, d.orElseThrow().floating().y());
    }

    @Test
    void detachRootPanelYieldsEmptyTree() {
        Optional<DockDragController.Detached> d = DockDragController.detach(A, "a", 0, 0);
        assertNull(d.orElseThrow().tree());
        assertEquals(A, d.orElseThrow().floating().content());
    }

    @Test
    void detachNestedReplacesInPlace() {
        DockNode tree = new DockNode.Split(DockNode.Split.Orientation.VERTICAL, 0.5,
                new DockNode.Split(DockNode.Split.Orientation.HORIZONTAL, 0.5, A, B), C);
        Optional<DockDragController.Detached> d = DockDragController.detach(tree, "a", 0, 0);
        assertEquals(new DockNode.Split(DockNode.Split.Orientation.VERTICAL, 0.5, B, C),
                d.orElseThrow().tree());
    }

    @Test
    void detachTabGroupMemberShrinksTheGroup() {
        DockNode tree = new DockNode.TabGroup(List.of("a", "b", "c"), 1);
        Optional<DockDragController.Detached> d = DockDragController.detach(tree, "b", 0, 0);
        assertEquals(new DockNode.TabGroup(List.of("a", "c"), 0), d.orElseThrow().tree());
        assertEquals(new DockNode.TabGroup(List.of("b"), 0),
                d.orElseThrow().floating().content());
    }

    @Test
    void detachLoneTabGroupMemberEmptiesTheTree() {
        DockNode tree = new DockNode.TabGroup(List.of("a"), 0);
        Optional<DockDragController.Detached> d = DockDragController.detach(tree, "a", 0, 0);
        assertNull(d.orElseThrow().tree());
        assertEquals(new DockNode.TabGroup(List.of("a"), 0),
                d.orElseThrow().floating().content());
    }

    @Test
    void detachUnknownOrNullIsSafe() {
        assertTrue(DockDragController.detach(A, "nope", 0, 0).isEmpty());
        assertTrue(DockDragController.detach(null, "a", 0, 0).isEmpty());
    }

    // ---- floater list ops (§32.7 move + collapse) ----

    @Test
    void movedAndToggledProduceNewLists() {
        List<FloatingWindow> floaters = List.of(
                new FloatingWindow(0, 0, 100, 80, false, A),
                new FloatingWindow(50, 60, 100, 80, false, B));
        List<FloatingWindow> moved =
                DockDragController.moved(floaters, 1, 120, 130);
        assertEquals(120, moved.get(1).x());
        assertEquals(130, moved.get(1).y());
        assertEquals(50, floaters.get(1).x(), "original list untouched");
        List<FloatingWindow> toggled = DockDragController.toggled(moved, 0);
        assertTrue(toggled.get(0).collapsed());
        assertThrows(IndexOutOfBoundsException.class,
                () -> DockDragController.moved(floaters, 7, 0, 0));
    }

    // ---- re-dock (§32.4/§32.7 edge wrap + tabify) ----

    @Test
    void redockEdgeWrapsTheTree() {
        FloatingWindow f = new FloatingWindow(0, 0, 200, 150, false, A);
        DockDragController.Redocked r = DockDragController.redock(
                B, List.of(f), 0, DockDragController.Zone.RIGHT);
        assertEquals(new DockNode.Split(DockNode.Split.Orientation.HORIZONTAL, 0.7,
                B, A), r.tree());
        assertTrue(r.floaters().isEmpty());
    }

    @Test
    void redockLeftGivesContentTheEdgeShare() {
        FloatingWindow f = new FloatingWindow(0, 0, 200, 150, false, A);
        DockDragController.Redocked r = DockDragController.redock(
                B, List.of(f), 0, DockDragController.Zone.LEFT);
        assertEquals(new DockNode.Split(DockNode.Split.Orientation.HORIZONTAL, 0.3,
                A, B), r.tree());
    }

    @Test
    void redockTopBottomUseVerticalSplits() {
        FloatingWindow f = new FloatingWindow(0, 0, 200, 150, false, A);
        assertEquals(new DockNode.Split(DockNode.Split.Orientation.VERTICAL, 0.3, A, B),
                DockDragController.redock(B, List.of(f), 0,
                        DockDragController.Zone.TOP).tree());
        assertEquals(new DockNode.Split(DockNode.Split.Orientation.VERTICAL, 0.7, B, A),
                DockDragController.redock(B, List.of(f), 0,
                        DockDragController.Zone.BOTTOM).tree());
    }

    @Test
    void redockCenterTabifiesIntoTheFirstPanel() {
        DockNode tree = new DockNode.Split(DockNode.Split.Orientation.HORIZONTAL, 0.5, A, B);
        FloatingWindow f = new FloatingWindow(0, 0, 200, 150, false, C);
        DockDragController.Redocked r = DockDragController.redock(
                tree, List.of(f), 0, DockDragController.Zone.CENTER);
        assertEquals(new DockNode.Split(DockNode.Split.Orientation.HORIZONTAL, 0.5,
                new DockNode.TabGroup(List.of("a", "c"), 0), B), r.tree());
    }

    @Test
    void redockCenterMergesTabGroupsDeduplicated() {
        DockNode tree = new DockNode.TabGroup(List.of("a", "b"), 1);
        FloatingWindow f = new FloatingWindow(0, 0, 200, 150, false,
                new DockNode.TabGroup(List.of("b", "x"), 0));
        DockDragController.Redocked r = DockDragController.redock(
                tree, List.of(f), 0, DockDragController.Zone.CENTER);
        assertEquals(new DockNode.TabGroup(List.of("a", "b", "x"), 0), r.tree());
    }

    @Test
    void redockCenterOnEmptyTreeTakesTheContent() {
        FloatingWindow f = new FloatingWindow(0, 0, 200, 150, false, A);
        assertEquals(A, DockDragController.redock(null, List.of(f), 0,
                DockDragController.Zone.CENTER).tree());
    }

    @Test
    void redockCenterWithSplitContentDocksAtTheBottom() {
        DockNode splitContent = new DockNode.Split(
                DockNode.Split.Orientation.HORIZONTAL, 0.5, A, B);
        FloatingWindow f = new FloatingWindow(0, 0, 200, 150, false, splitContent);
        assertEquals(new DockNode.Split(DockNode.Split.Orientation.VERTICAL, 0.7,
                C, splitContent),
                DockDragController.redock(C, List.of(f), 0,
                        DockDragController.Zone.CENTER).tree());
    }
}
