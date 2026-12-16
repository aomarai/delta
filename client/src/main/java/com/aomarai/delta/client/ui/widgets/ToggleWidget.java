package com.aomarai.delta.client.ui.widgets;

import com.aomarai.delta.client.ui.layout.LayoutBox;

/**
 * Checkbox/switch with a label (§32.15 widget set): the editor shell's
 * boolean options row. Pure state machine — bounds in, events in,
 * decisions out. The label is a translation key; the screen resolves
 * and draws it.
 *
 * <p>States mirror {@link ButtonWidget} (its public {@code State} enum
 * is reused rather than duplicated — §32.5 default/hover/pressed/
 * disabled-with-reason), and click resolution follows the same
 * press-starts-inside/release-inside rules. Unlike a button, a fired
 * toggle also flips the value: activation and state change are one
 * act, so the widget's {@link #value()} always reflects user intent.
 */
public final class ToggleWidget {

    private final String actionId;
    private final String labelKey;

    private boolean value;
    private LayoutBox bounds;
    private ButtonWidget.State state = ButtonWidget.State.DEFAULT;
    private boolean focused;
    private String disabledReason;

    public ToggleWidget(String actionId, String labelKey, boolean initial) {
        if (actionId == null || actionId.isEmpty()) {
            throw new IllegalArgumentException("actionId");
        }
        if (labelKey == null) {
            throw new IllegalArgumentException("labelKey");
        }
        this.actionId = actionId;
        this.labelKey = labelKey;
        this.value = initial;
    }

    public String actionId() {
        return actionId;
    }

    /** The label translation key; the screen renders it. */
    public String labelKey() {
        return labelKey;
    }

    public boolean value() {
        return value;
    }

    /** Silent set — fires no action; for code that just knows the state. */
    public void setValue(boolean value) {
        this.value = value;
    }

    /** Flips the value silently (no action fired). */
    public void toggle() {
        value = !value;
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
    }

    public void enable() {
        disabledReason = null;
        state = ButtonWidget.State.DEFAULT;
    }

    /** Hover tracking; press and disabled states are not stomped. */
    public void mouseMoved(double x, double y) {
        if (!isEnabled() || state == ButtonWidget.State.PRESSED || bounds == null) {
            return;
        }
        state = bounds.contains(x, y) ? ButtonWidget.State.HOVER
                : ButtonWidget.State.DEFAULT;
    }

    /** Returns true when the press was consumed (inside + enabled). */
    public boolean mousePressed(double x, double y) {
        if (!isEnabled() || bounds == null || !bounds.contains(x, y)) {
            return false;
        }
        state = ButtonWidget.State.PRESSED;
        return true;
    }

    /**
     * Release: flips the value and returns the action id when the
     * press started inside and the release is still inside (drag-out
     * cancels — §32.6); restores the visual state either way.
     */
    public String mouseReleased(double x, double y) {
        if (state != ButtonWidget.State.PRESSED) {
            return null;
        }
        boolean inside = bounds != null && bounds.contains(x, y) && isEnabled();
        state = inside ? ButtonWidget.State.HOVER : ButtonWidget.State.DEFAULT;
        if (!inside) {
            return null;
        }
        value = !value;
        return actionId;
    }

    /** Keyboard activation while focused (§32.13 "Enter or Space to activate"). */
    public String keyPressed(int keyCode) {
        if (!focused || !isEnabled()) {
            return null;
        }
        if (keyCode == ButtonWidget.KEY_ENTER || keyCode == ButtonWidget.KEY_SPACE) {
            value = !value;
            return actionId;
        }
        return null;
    }
}
