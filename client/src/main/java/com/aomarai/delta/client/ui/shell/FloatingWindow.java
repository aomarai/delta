package com.aomarai.delta.client.ui.shell;

import com.aomarai.delta.client.ui.dock.DockNode;

/**
 * A floating window (§32.7 "floating windows remember position,
 * collapse to title bar"): screen-coordinate position and size plus
 * the dock content it hosts (a panel, tab group or subtree).
 *
 * <p>Floaters live OUTSIDE the dock tree — the tree stays the dock-area
 * arrangement (§32.4 "never covered by permanent panels beyond the
 * docks"), and the floaters list rides alongside it in the persisted
 * shell config (§32.16), so position memory is just codec round-trip.
 * Pure immutable data; the screen owns the drag state machine that
 * produces moved/toggled copies via {@link DockDragController}.
 */
public record FloatingWindow(int x, int y, int w, int h, boolean collapsed,
        DockNode content) {

    /** Default floating size in logical pixels (§32.5 4px-grid friendly). */
    public static final int DEFAULT_W = 240;
    public static final int DEFAULT_H = 180;

    public FloatingWindow {
        if (x < 0 || y < 0) {
            throw new IllegalArgumentException("floating position must be >= 0");
        }
        if (w <= 0 || h <= 0) {
            throw new IllegalArgumentException("floating size must be > 0");
        }
        if (content == null) {
            throw new IllegalArgumentException("floating content");
        }
    }

    /** The same window moved to (nx, ny) — position memory is a new record. */
    public FloatingWindow moved(int nx, int ny) {
        return new FloatingWindow(nx, ny, w, h, collapsed, content);
    }

    /** The same window with its collapsed state flipped (§32.7 title bar). */
    public FloatingWindow toggled() {
        return new FloatingWindow(x, y, w, h, !collapsed, content);
    }

    /** Height the window occupies right now: title bar only when collapsed. */
    public int drawHeight(int titleHeight) {
        return collapsed ? titleHeight : h;
    }
}
