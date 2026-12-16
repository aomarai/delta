package com.aomarai.delta.client.ui.widgets;

import com.aomarai.delta.client.ui.layout.LayoutBox;

/**
 * The spike's retained-mode widget seed (§32.15 widget set; §32.5 "every
 * control defines default/hover/pressed/focused/selected/disabled-
 * with-reason/error states"). Pure state machine — bounds in, events
 * in, decisions out — so UI1/UI2 build the full v1 set on tested
 * behavior, not on rendering glue.
 *
 * <p>State model: {@code State} covers the visual dimensions; focus is
 * an orthogonal flag (the focus ring is drawn from it, §32.13 "visible
 * focus"); disabled carries the §32.5 "disabled-with-reason" payload.
 * Click resolution follows z-order upstream (the screen hit-tests first,
 * {@code com.aomarai.delta.client.ui.layout.HitTester}) — the widget
 * only ever sees events already routed to it.
 */
public final class ButtonWidget {

    /** GLFW key codes for activation (the game-facing layer passes these through). */
    public static final int KEY_ENTER = 257;
    public static final int KEY_SPACE = 32;

    public enum State { DEFAULT, HOVER, PRESSED, DISABLED }

    private final String actionId;
    private final String label;

    private LayoutBox bounds;
    private State state = State.DEFAULT;
    private boolean focused;
    private String disabledReason;

    public ButtonWidget(String actionId, String label) {
        if (actionId == null || actionId.isEmpty()) {
            throw new IllegalArgumentException("actionId");
        }
        if (label == null) {
            throw new IllegalArgumentException("label");
        }
        this.actionId = actionId;
        this.label = label;
    }

    public String actionId() {
        return actionId;
    }

    public String label() {
        return label;
    }

    public LayoutBox bounds() {
        return bounds;
    }

    public State state() {
        return state;
    }

    public boolean isFocused() {
        return focused;
    }

    public boolean isEnabled() {
        return disabledReason == null;
    }

    /** §32.5 disabled-with-reason: the payload the tooltip/toast shows. */
    public String disabledReason() {
        return disabledReason;
    }

    public void setBounds(LayoutBox bounds) {
        this.bounds = bounds;
    }

    public void setFocused(boolean focused) {
        this.focused = focused;
    }

    public void disable(String reason) {
        if (reason == null || reason.isEmpty()) {
            throw new IllegalArgumentException("disabled-with-reason (§32.5)");
        }
        disabledReason = reason;
        state = State.DISABLED;
    }

    public void enable() {
        disabledReason = null;
        state = State.DEFAULT;
    }

    /** Hover tracking; press and disabled states are not stomped. */
    public void mouseMoved(double x, double y) {
        if (!isEnabled() || state == State.PRESSED || bounds == null) {
            return;
        }
        state = bounds.contains(x, y) ? State.HOVER : State.DEFAULT;
    }

    /** Returns true when the press was consumed (inside + enabled). */
    public boolean mousePressed(double x, double y) {
        if (!isEnabled() || bounds == null || !bounds.contains(x, y)) {
            return false;
        }
        state = State.PRESSED;
        return true;
    }

    /**
     * Release: fires the action when the press started inside and the
     * release is still inside (a drag-out cancels — §32.6 button
     * semantics), restores the visual state either way. Returns the
     * action id when it fired, null otherwise.
     */
    public String mouseReleased(double x, double y) {
        if (state != State.PRESSED) {
            return null;
        }
        boolean inside = bounds != null && bounds.contains(x, y) && isEnabled();
        state = inside ? State.HOVER : State.DEFAULT;
        return inside ? actionId : null;
    }

    /** Keyboard activation while focused (§32.13 "Enter or Space to activate"). */
    public String keyPressed(int keyCode) {
        if (!focused || !isEnabled()) {
            return null;
        }
        return keyCode == KEY_ENTER || keyCode == KEY_SPACE ? actionId : null;
    }
}
