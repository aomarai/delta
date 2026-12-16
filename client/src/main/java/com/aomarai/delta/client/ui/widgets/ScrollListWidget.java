package com.aomarai.delta.client.ui.widgets;

import com.aomarai.delta.client.ui.layout.LayoutBox;
import java.util.List;

/**
 * Virtualized row list with selection and hover (§32.15 widget set):
 * palette grid rows, command-history lists. Pure state machine —
 * bounds in, events in, decisions out. The widget knows only row
 * geometry ({@code rowHeight}, {@code viewportHeight}); the screen's
 * draw loop asks {@link #rowTopPx(int)} where each visible row starts.
 * Only the rows intersecting the viewport ever need drawing — the
 * list itself never materializes render data.
 *
 * <p>Selection is set on press and confirmed on release inside the
 * same row (the {@link #mouseReleased} return carries the action id);
 * hover is a pure query so the screen can highlight history rows.
 */
public final class ScrollListWidget {

    /** GLFW 3 key codes (glfw3 keys group). */
    public static final int KEY_ENTER = 257; // GLFW_KEY_ENTER
    public static final int KEY_UP = 265; // GLFW_KEY_UP
    public static final int KEY_DOWN = 264; // GLFW_KEY_DOWN

    /** Wheel lines scrolled per notch (§32.13 scroll semantics). */
    private static final int LINES_PER_NOTCH = 3;

    /** One list entry: stable id plus its label translation key. */
    public record Row(String id, String label) {
        public Row {
            if (id == null || id.isEmpty()) {
                throw new IllegalArgumentException("row id");
            }
            if (label == null) {
                throw new IllegalArgumentException("label");
            }
        }
    }

    private final String actionId;
    private final int rowHeight;
    private final int viewportHeight;

    private List<Row> rows = List.of();
    private int selectedIndex = -1;
    private int scrollOffset;
    private LayoutBox bounds;
    private boolean focused;
    private int hoverIndex = -1;
    private int pressedIndex = -1;

    public ScrollListWidget(String actionId, int rowHeight, int viewportHeight) {
        if (actionId == null || actionId.isEmpty()) {
            throw new IllegalArgumentException("actionId");
        }
        if (rowHeight <= 0) {
            throw new IllegalArgumentException("rowHeight must be > 0");
        }
        if (viewportHeight <= 0) {
            throw new IllegalArgumentException("viewportHeight must be > 0");
        }
        this.actionId = actionId;
        this.rowHeight = rowHeight;
        this.viewportHeight = viewportHeight;
    }

    public String actionId() {
        return actionId;
    }

    public int rowHeight() {
        return rowHeight;
    }

    public int viewportHeight() {
        return viewportHeight;
    }

    /** Replaces the rows: selection clears, scroll clamps to the new max. */
    public void setRows(List<Row> newRows) {
        if (newRows == null) {
            throw new IllegalArgumentException("rows");
        }
        rows = List.copyOf(newRows);
        selectedIndex = -1;
        hoverIndex = -1;
        pressedIndex = -1;
        scrollOffset = Math.min(scrollOffset, maxScrollOffset());
    }

    public List<Row> rows() {
        return rows;
    }

    public int selectedIndex() {
        return selectedIndex;
    }

    /** Clamped to {@code [-1, rows.size()-1]}; -1 clears the selection. */
    public void setSelectedIndex(int index) {
        selectedIndex = Math.max(-1, Math.min(index, rows.size() - 1));
    }

    public int scrollOffset() {
        return scrollOffset;
    }

    public int maxScrollOffset() {
        return Math.max(0, rows.size() * rowHeight - viewportHeight);
    }

    /** Scrolls by {@code lines} (negative = up), clamped to [0, max]. */
    public void scrollBy(int lines) {
        scrollOffset = Math.max(0,
                Math.min(scrollOffset + lines, maxScrollOffset()));
    }

    /** Wheel scroll: {@code dy} is notches; 3 lines per notch, up is +dy. */
    public void mouseScrolled(double dx, double dy) {
        scrollBy((int) (-dy * LINES_PER_NOTCH));
    }

    public int visibleRowCount() {
        return viewportHeight / rowHeight;
    }

    /** Null-safe row lookup: out-of-range indices yield null. */
    public Row rowAt(int index) {
        return index >= 0 && index < rows.size() ? rows.get(index) : null;
    }

    /** Top edge of a row in viewport pixels, for the screen's draw loop. */
    public int rowTopPx(int index) {
        return index * rowHeight - scrollOffset;
    }

    public LayoutBox bounds() {
        return bounds;
    }

    public void setBounds(LayoutBox bounds) {
        this.bounds = bounds;
    }

    public boolean isFocused() {
        return focused;
    }

    public void setFocused(boolean focused) {
        this.focused = focused;
    }

    /** Row id under the cursor within bounds and scroll, null otherwise. */
    public String clickedRowId(double x, double y) {
        Row row = rowAtPoint(x, y);
        return row == null ? null : row.id();
    }

    /** Row id under the cursor — the history hover highlight query. */
    public String hoveredRowId(double x, double y) {
        return clickedRowId(x, y);
    }

    public void mouseMoved(double x, double y) {
        hoverIndex = rowIndexAt(x, y);
    }

    /** Selects the row under the cursor (if any) and starts a press there. */
    public void mousePressed(double x, double y) {
        int index = rowIndexAt(x, y);
        if (index >= 0) {
            selectedIndex = index;
            pressedIndex = index;
        } else {
            pressedIndex = -1;
        }
    }

    /**
     * Returns the action id when press and release landed on the same
     * row (selection was already set by the press), null otherwise.
     */
    public String mouseReleased(double x, double y) {
        if (pressedIndex < 0) {
            return null;
        }
        String fired = rowIndexAt(x, y) == pressedIndex ? actionId : null;
        pressedIndex = -1;
        return fired;
    }

    /**
     * Keyboard navigation while focused (§32.13): UP/DOWN move the
     * selection with scroll-into-view, ENTER fires on the selected
     * row. All other keys return null and change nothing.
     */
    public String keyPressed(int keyCode) {
        if (!focused) {
            return null;
        }
        if (keyCode == KEY_ENTER) {
            return selectedIndex >= 0 ? actionId : null;
        }
        if (rows.isEmpty()) {
            return null;
        }
        if (keyCode == KEY_UP) {
            moveSelection(selectedIndex < 0 ? rows.size() - 1
                    : Math.max(0, selectedIndex - 1));
        } else if (keyCode == KEY_DOWN) {
            moveSelection(selectedIndex < 0 ? 0
                    : Math.min(rows.size() - 1, selectedIndex + 1));
        }
        return null;
    }

    private void moveSelection(int index) {
        selectedIndex = Math.max(0, Math.min(index, rows.size() - 1));
        scrollIntoView(selectedIndex);
    }

    private void scrollIntoView(int index) {
        int top = index * rowHeight;
        if (top < scrollOffset) {
            scrollOffset = top;
        }
        int bottom = top + rowHeight;
        if (bottom > scrollOffset + viewportHeight) {
            scrollOffset = bottom - viewportHeight;
        }
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScrollOffset()));
    }

    private Row rowAtPoint(double x, double y) {
        int index = rowIndexAt(x, y);
        return index < 0 ? null : rows.get(index);
    }

    private int rowIndexAt(double x, double y) {
        if (bounds == null || !bounds.contains(x, y)) {
            return -1;
        }
        int index = (int) ((y - bounds.y() + scrollOffset) / rowHeight);
        return index >= 0 && index < rows.size() ? index : -1;
    }
}
