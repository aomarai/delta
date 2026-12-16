package com.aomarai.delta.client.ui.layout;

import java.util.List;

/**
 * One node of the layout tree: a row or column with a gap and ordered
 * children (§32.15 layout engine). Immutable and identity-comparable —
 * "cached between frames and recomputed only on change" works because a
 * changed layout IS a new tree; the engine's cache keys on node
 * identity plus constraints.
 */
public record LayoutNode(Orientation orientation, int gap, List<Child> children) {

    public enum Orientation { ROW, COLUMN }

    /** A child plus how it claims main-axis space. */
    public record Child(SizeSpec spec, LayoutNode node) {
        public Child {
            if (spec == null || node == null) {
                throw new IllegalArgumentException("spec and node required");
            }
        }
    }

    public LayoutNode {
        if (orientation == null) {
            throw new IllegalArgumentException("orientation");
        }
        if (gap < 0) {
            throw new IllegalArgumentException("gap must be >= 0");
        }
        children = List.copyOf(children);
    }

    /** Row helper. */
    public static LayoutNode row(int gap, Child... children) {
        return new LayoutNode(Orientation.ROW, gap, List.of(children));
    }

    /** Column helper. */
    public static LayoutNode column(int gap, Child... children) {
        return new LayoutNode(Orientation.COLUMN, gap, List.of(children));
    }

    /** Leaf helper: an empty node (surfaces, spacers). */
    public static LayoutNode leaf() {
        return new LayoutNode(Orientation.ROW, 0, List.of());
    }
}
