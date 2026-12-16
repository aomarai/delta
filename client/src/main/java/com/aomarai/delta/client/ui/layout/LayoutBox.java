package com.aomarai.delta.client.ui.layout;

/**
 * One laid-out node: its tree node plus the absolute logical-pixel rect
 * the engine assigned (§32.15 "all coordinates are logical pixels").
 * Immutable; the screen's hit testing and drawing both read these.
 */
public record LayoutBox(LayoutNode node, int x, int y, int width, int height) {

    public LayoutBox {
        if (node == null) {
            throw new IllegalArgumentException("node");
        }
        if (width < 0 || height < 0) {
            throw new IllegalArgumentException("negative extent: "
                    + width + "x" + height);
        }
    }

    /** Half-open containment: {@code [x, x+width) × [y, y+height)}. */
    public boolean contains(double px, double py) {
        return px >= x && px < x + width && py >= y && py < y + height;
    }
}
