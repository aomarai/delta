package com.aomarai.delta.client.ui.layout;

import java.util.List;

/**
 * The engine's output: the root box plus every node's box in tree
 * (pre-order) sequence. {@code boxes} is the paint-order candidate list —
 * panels paint in this order and {@code HitTester} walks it topmost
 * first (§32.15 "hit testing respects z-order").
 */
public record LayoutResult(LayoutBox root, List<LayoutBox> boxes) {

    public LayoutResult {
        boxes = List.copyOf(boxes);
    }

    /** The box for {@code node}, or null when the node is not in the tree. */
    public LayoutBox boxOf(LayoutNode node) {
        for (LayoutBox b : boxes) {
            if (b.node() == node) {
                return b;
            }
        }
        return null;
    }
}
