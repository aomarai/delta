package com.aomarai.delta.client.ui.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The §32.15 layout engine's decision table: fixed/grow/auto sizing,
 * gap, cross-axis stretch, largest-remainder rounding, the documented
 * overflow policy, and the cache contract ("cached between frames and
 * recomputed only on change").
 */
class LayoutEngineTest {

    private static final SizeMeasurer CONST_40 = node -> 40;
    private static final SizeMeasurer CONST_500 = node -> 500;

    @Test
    void fixedRowPositionsAndGap() {
        LayoutNode root = LayoutNode.row(4,
                new LayoutNode.Child(SizeSpec.fixed(50), LayoutNode.leaf()),
                new LayoutNode.Child(SizeSpec.fixed(30), LayoutNode.leaf()));
        LayoutResult result = new LayoutEngine().layout(root, 100, 20, CONST_40);
        assertEquals(100, result.root().width());
        LayoutBox first = result.boxes().get(1);
        LayoutBox second = result.boxes().get(2);
        assertEquals(0, first.x());
        assertEquals(50, first.width());
        assertEquals(54, second.x(), "50 + gap 4");
        assertEquals(30, second.width());
    }

    @Test
    void growDistributionUsesLargestRemainder() {
        LayoutNode root = LayoutNode.row(0,
                new LayoutNode.Child(SizeSpec.grow(1, 0, 1000), LayoutNode.leaf()),
                new LayoutNode.Child(SizeSpec.grow(1, 0, 1000), LayoutNode.leaf()),
                new LayoutNode.Child(SizeSpec.grow(1, 0, 1000), LayoutNode.leaf()));
        LayoutResult result = new LayoutEngine().layout(root, 100, 20, CONST_40);
        // 100/3 floors to 33+33+33; the 1 leftover px goes to the first
        // child (equal weights → stable child order).
        assertEquals(34, result.boxes().get(1).width());
        assertEquals(33, result.boxes().get(2).width());
        assertEquals(33, result.boxes().get(3).width());
    }

    @Test
    void autoClampsToMinMax() {
        LayoutNode root = LayoutNode.row(0,
                new LayoutNode.Child(SizeSpec.auto(10, 100), LayoutNode.leaf()));
        LayoutResult result = new LayoutEngine().layout(root, 500, 20, CONST_40);
        assertEquals(40, result.boxes().get(1).width(), "measured 40 within bounds");

        LayoutNode clamped = LayoutNode.row(0,
                new LayoutNode.Child(SizeSpec.auto(10, 30), LayoutNode.leaf()));
        assertEquals(30, new LayoutEngine().layout(clamped, 500, 20, CONST_500)
                .boxes().get(1).width(), "measured 500 clamps to max 30");
    }

    @Test
    void columnStretchesCrossAxis() {
        LayoutNode root = LayoutNode.column(2,
                new LayoutNode.Child(SizeSpec.fixed(10), LayoutNode.leaf()),
                new LayoutNode.Child(SizeSpec.grow(1, 0, 1000), LayoutNode.leaf()));
        LayoutResult result = new LayoutEngine().layout(root, 40, 60, CONST_40);
        LayoutBox fixed = result.boxes().get(1);
        LayoutBox grown = result.boxes().get(2);
        assertEquals(40, fixed.width(), "cross axis stretches");
        assertEquals(10, fixed.height());
        assertEquals(0, fixed.y());
        assertEquals(48, grown.height(), "60 - 10 - gap 2");
        assertEquals(12, grown.y());
        assertEquals(40, grown.width());
    }

    @Test
    void overflowShrinksAutoChildrenFirst() {
        LayoutNode root = LayoutNode.row(0,
                new LayoutNode.Child(SizeSpec.auto(0, 100), LayoutNode.leaf()),
                new LayoutNode.Child(SizeSpec.fixed(20), LayoutNode.leaf()));
        // Measured 40 + fixed 20 = 60 into width 30: AUTO gives up 30
        // (down to its min 0 → 10), FIXED is exact.
        LayoutResult result = new LayoutEngine().layout(root, 30, 20, CONST_40);
        assertEquals(10, result.boxes().get(1).width());
        assertEquals(20, result.boxes().get(2).width());
    }

    @Test
    void cacheReturnsSameResultUntilSomethingChanges() {
        LayoutEngine engine = new LayoutEngine();
        LayoutNode root = LayoutNode.row(4,
                new LayoutNode.Child(SizeSpec.fixed(50), LayoutNode.leaf()));
        LayoutResult first = engine.layout(root, 100, 20, CONST_40);
        assertSame(first, engine.layout(root, 100, 20, CONST_40),
                "same tree + constraints + measurer = cached");

        LayoutResult wider = engine.layout(root, 120, 20, CONST_40);
        assertTrue(wider != first, "constraint change recomputes");
        assertEquals(120, wider.root().width());

        LayoutNode twin = LayoutNode.row(4,
                new LayoutNode.Child(SizeSpec.fixed(50), LayoutNode.leaf()));
        LayoutResult other = engine.layout(twin, 100, 20, CONST_40);
        assertTrue(other != first, "a new tree is a change, even if identical");
        assertEquals(first.boxes().size(), other.boxes().size());
    }

    @Test
    void emptyRootIsJustItsBox() {
        LayoutResult result = new LayoutEngine().layout(LayoutNode.leaf(), 12, 34,
                CONST_40);
        assertEquals(1, result.boxes().size());
        assertEquals(12, result.root().width());
        assertEquals(34, result.root().height());
    }

    @Test
    void negativeConstraintsThrow() {
        LayoutEngine engine = new LayoutEngine();
        assertThrows(IllegalArgumentException.class,
                () -> engine.layout(LayoutNode.leaf(), -1, 10, CONST_40));
        assertThrows(IllegalArgumentException.class,
                () -> engine.layout(LayoutNode.leaf(), 10, -1, CONST_40));
        assertThrows(IllegalArgumentException.class,
                () -> engine.layout(null, 10, 10, CONST_40));
    }

    @Test
    void childOrderIsPaintOrder() {
        LayoutNode root = LayoutNode.row(0,
                new LayoutNode.Child(SizeSpec.fixed(10), LayoutNode.leaf()),
                new LayoutNode.Child(SizeSpec.fixed(10),
                        LayoutNode.column(0,
                                new LayoutNode.Child(SizeSpec.fixed(10),
                                        LayoutNode.leaf()))));
        LayoutResult result = new LayoutEngine().layout(root, 100, 10, CONST_40);
        List<LayoutBox> boxes = result.boxes();
        assertEquals(4, boxes.size());
        // Pre-order: root, first child, second child, nested leaf — the
        // nested leaf's box is inside the second child's box.
        LayoutBox second = boxes.get(2);
        LayoutBox nested = boxes.get(3);
        assertTrue(nested.x() >= second.x() && nested.y() >= second.y(),
                "paint order nests");
        assertEquals(10, nested.width());
    }
}
