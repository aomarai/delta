package com.aomarai.delta.client.ui.widgets;

import com.aomarai.delta.client.ui.layout.LayoutBox;
import com.aomarai.delta.client.ui.layout.LayoutNode;
import java.util.ArrayList;
import java.util.List;

/**
 * Combo select with popup (§32.15 widget set). Pure state machine —
 * bounds in, events in, decisions out. Options are translation keys
 * (or verbatim tokens) the screen resolves and draws; the widget only
 * owns selection and popup geometry, handed to the renderer via
 * {@link #popupBoxes()}.
 *
 * <p>Press/release resolution follows {@link ButtonWidget}: press
 * inside a popup row marks a candidate, release on the same row
 * confirms; release anywhere outside the popup closes it. Keyboard:
 * ENTER/SPACE open, UP/DOWN clamp the selection while open (never
 * wraps), ENTER confirms, ESC closes without firing. The screen's
 * escape cascade owns ESC globally (§32.13) — this ESC branch is only
 * reached when the cascade routes the key to the focused dropdown.
 */
public final class DropdownWidget {

    /** GLFW 3 key codes (glfw3 keys group); ENTER/SPACE mirror ButtonWidget. */
    public static final int KEY_ENTER = 257; // GLFW_KEY_ENTER
    public static final int KEY_SPACE = 32; // GLFW_KEY_SPACE
    public static final int KEY_ESCAPE = 256; // GLFW_KEY_ESCAPE
    public static final int KEY_UP = 265; // GLFW_KEY_UP
    public static final int KEY_DOWN = 264; // GLFW_KEY_DOWN

    /** Fixed popup row height in logical pixels (§32.15). */
    public static final int ROW_HEIGHT_PX = 20;

    private final String actionId;
    private final List<String> options;

    private int selectedIndex;
    private boolean open;
    private LayoutBox bounds;
    private ButtonWidget.State state = ButtonWidget.State.DEFAULT;
    private boolean focused;
    private String disabledReason;
    private int candidateRow = -1;
    private boolean pressedInHeader;

    public DropdownWidget(String actionId, List<String> optionKeys) {
        if (actionId == null || actionId.isEmpty()) {
            throw new IllegalArgumentException("actionId");
        }
        if (optionKeys == null || optionKeys.isEmpty()) {
            throw new IllegalArgumentException("at least one option required");
        }
        this.actionId = actionId;
        this.options = List.copyOf(optionKeys);
    }

    public String actionId() {
        return actionId;
    }

    public List<String> options() {
        return options;
    }

    public int optionCount() {
        return options.size();
    }

    public int rowHeightPx() {
        return ROW_HEIGHT_PX;
    }

    public int selectedIndex() {
        return selectedIndex;
    }

    /** Clamped to {@code [0, optionCount-1]}. */
    public void setSelectedIndex(int index) {
        selectedIndex = Math.max(0, Math.min(index, options.size() - 1));
    }

    /** The selected option's key — the screen resolves it. */
    public String selected() {
        return options.get(selectedIndex);
    }

    public boolean isOpen() {
        return open;
    }

    public void setOpen(boolean open) {
        this.open = open;
    }

    public LayoutBox bounds() {
        return bounds;
    }

    public void setBounds(LayoutBox bounds) {
        this.bounds = bounds;
    }

    public ButtonWidget.State state() {
        return state;
    }

    public boolean isFocused() {
        return focused;
    }

    public void setFocused(boolean focused) {
        this.focused = focused;
    }

    public boolean isEnabled() {
        return disabledReason == null;
    }

    /** §32.5 disabled-with-reason: the payload the tooltip/toast shows. */
    public String disabledReason() {
        return disabledReason;
    }

    public void disable(String reason) {
        if (reason == null || reason.isEmpty()) {
            throw new IllegalArgumentException("disabled-with-reason (§32.5)");
        }
        disabledReason = reason;
        state = ButtonWidget.State.DISABLED;
        open = false;
    }

    public void enable() {
        disabledReason = null;
        state = ButtonWidget.State.DEFAULT;
    }

    /**
     * Popup geometry for the screen's draw loop: starts at the header
     * bottom, one {@link #rowHeightPx()} row per option, header width.
     * Empty while closed (or with no bounds yet).
     */
    public List<LayoutBox> popupBoxes() {
        if (!open || bounds == null) {
            return List.of();
        }
        List<LayoutBox> boxes = new ArrayList<>(options.size());
        for (int i = 0; i < options.size(); i++) {
            boxes.add(new LayoutBox(LayoutNode.leaf(), bounds.x(),
                    bounds.y() + bounds.height() + i * ROW_HEIGHT_PX,
                    bounds.width(), ROW_HEIGHT_PX));
        }
        return boxes;
    }

    /** Hover tracking on the header; disabled state is never stomped. */
    public void mouseMoved(double x, double y) {
        if (!isEnabled() || bounds == null) {
            return;
        }
        state = bounds.contains(x, y) ? ButtonWidget.State.HOVER
                : ButtonWidget.State.DEFAULT;
    }

    /**
     * Returns true when the press is consumed (on the enabled header,
     * or on an open popup row — a candidate the release confirms).
     */
    public boolean mousePressed(double x, double y) {
        if (!isEnabled()) {
            return false;
        }
        int row = open ? popupRowAt(x, y) : -1;
        candidateRow = row;
        pressedInHeader = bounds != null && bounds.contains(x, y);
        return pressedInHeader || row >= 0;
    }

    /**
     * Release: closed header toggles the popup open (no action); an
     * open popup confirms a candidate row (select, close, fire the
     * action id); any other release closes the popup without firing.
     */
    public String mouseReleased(double x, double y) {
        if (!isEnabled()) {
            pressedInHeader = false;
            candidateRow = -1;
            return null;
        }
        String fired = null;
        if (!open) {
            if (pressedInHeader && bounds != null && bounds.contains(x, y)) {
                open = true;
                state = ButtonWidget.State.HOVER;
            }
        } else if (candidateRow >= 0 && popupRowAt(x, y) == candidateRow) {
            selectedIndex = candidateRow;
            open = false;
            fired = actionId;
        } else {
            open = false;
        }
        pressedInHeader = false;
        candidateRow = -1;
        return fired;
    }

    /**
     * Keyboard while focused (§32.13). ENTER/SPACE open when closed;
     * while open, UP/DOWN clamp the selection, ENTER selects and
     * closes (firing the action id), ESC closes without firing.
     */
    public String keyPressed(int keyCode) {
        if (!focused || !isEnabled()) {
            return null;
        }
        if (!open) {
            if (keyCode == KEY_ENTER || keyCode == KEY_SPACE) {
                open = true;
                state = ButtonWidget.State.HOVER;
            }
            return null;
        }
        if (keyCode == KEY_ESCAPE) {
            open = false;
            return null;
        }
        if (keyCode == KEY_ENTER) {
            open = false;
            return actionId;
        }
        if (keyCode == KEY_UP) {
            setSelectedIndex(selectedIndex - 1);
            return null;
        }
        if (keyCode == KEY_DOWN) {
            setSelectedIndex(selectedIndex + 1);
            return null;
        }
        return null;
    }

    private int popupRowAt(double x, double y) {
        if (bounds == null) {
            return -1;
        }
        for (int i = 0; i < options.size(); i++) {
            int top = bounds.y() + bounds.height() + i * ROW_HEIGHT_PX;
            if (x >= bounds.x() && x < bounds.x() + bounds.width()
                    && y >= top && y < top + ROW_HEIGHT_PX) {
                return i;
            }
        }
        return -1;
    }
}
