package com.aomarai.delta.client.ui.layout;

import java.util.ArrayList;
import java.util.List;

/**
 * Z-order hit testing (§32.15 "hit testing respects z-order"). The
 * paint-order candidate list comes from {@link LayoutResult#boxes()}
 * (tree pre-order = paint order); a hit walks it topmost first and
 * returns the first containing box, so overlapping panels resolve to
 * whichever one was drawn last.
 */
public final class HitTester {

    private HitTester() {}

    /** Topmost box containing the point, or null (viewport fall-through). */
    public static LayoutBox hitTestTopmost(List<LayoutBox> paintOrder, double x, double y) {
        for (int i = paintOrder.size() - 1; i >= 0; i--) {
            LayoutBox b = paintOrder.get(i);
            if (b.contains(x, y)) {
                return b;
            }
        }
        return null;
    }

    /** Every containing box, topmost first (tooltip/stack resolution). */
    public static List<LayoutBox> hitTestAllTopmostFirst(List<LayoutBox> paintOrder,
            double x, double y) {
        List<LayoutBox> hits = new ArrayList<>();
        for (int i = paintOrder.size() - 1; i >= 0; i--) {
            LayoutBox b = paintOrder.get(i);
            if (b.contains(x, y)) {
                hits.add(b);
            }
        }
        return List.copyOf(hits);
    }
}
