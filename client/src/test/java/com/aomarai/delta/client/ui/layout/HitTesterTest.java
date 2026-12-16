package com.aomarai.delta.client.ui.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * §32.15 "hit testing respects z-order" — the paint-order list walks
 * topmost first, half-open containment.
 */
class HitTesterTest {

    private static final LayoutNode NODE_A = LayoutNode.leaf();
    private static final LayoutNode NODE_B = LayoutNode.leaf();
    private static final LayoutNode NODE_C = LayoutNode.leaf();

    @Test
    void topmostWinOnOverlap() {
        List<LayoutBox> paint = List.of(
                new LayoutBox(NODE_A, 0, 0, 100, 100),
                new LayoutBox(NODE_B, 50, 50, 100, 100));
        LayoutBox hit = HitTester.hitTestTopmost(paint, 60, 60);
        assertSame(NODE_B, hit.node(), "B painted later wins the overlap");
    }

    @Test
    void missReturnsNull() {
        assertNull(HitTester.hitTestTopmost(
                List.of(new LayoutBox(NODE_A, 0, 0, 10, 10)), 20, 20));
    }

    @Test
    void containmentIsHalfOpen() {
        LayoutBox box = new LayoutBox(NODE_A, 0, 0, 10, 10);
        List<LayoutBox> paint = List.of(box);
        assertEquals(box, HitTester.hitTestTopmost(paint, 0, 0), "top-left in");
        assertEquals(box, HitTester.hitTestTopmost(paint, 9.999, 9.999));
        assertNull(HitTester.hitTestTopmost(paint, 10, 5), "right edge out");
        assertNull(HitTester.hitTestTopmost(paint, 5, 10), "bottom edge out");
    }

    @Test
    void hitAllIsTopmostFirst() {
        List<LayoutBox> paint = List.of(
                new LayoutBox(NODE_A, 0, 0, 100, 100),
                new LayoutBox(NODE_C, 10, 10, 10, 10),
                new LayoutBox(NODE_B, 5, 5, 50, 50));
        List<LayoutBox> hits = HitTester.hitTestAllTopmostFirst(paint, 12, 12);
        assertEquals(3, hits.size());
        // Paint list order IS z-order: last painted (B) is topmost.
        assertSame(NODE_B, hits.get(0).node(), "topmost first");
        assertSame(NODE_C, hits.get(1).node());
        assertSame(NODE_A, hits.get(2).node());
    }
}
