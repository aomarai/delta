package com.aomarai.delta.client.ui.widgets;

import com.aomarai.delta.client.ui.layout.LayoutBox;

/**
 * Single-line text input for the editor shell (§32.15 widget set): the
 * palette search box and any future text fields. Pure state machine —
 * bounds in, events in, decisions out. All user-facing copy is a
 * translation key the screen resolves (§32.5 control states); the
 * widget never holds literal display text.
 *
 * <p>Keys are routed only while focused (§32.13 keyboard/focus); focus
 * never steals or clears text — the field changes only on input.
 * Click resolution follows z-order upstream (the screen hit-tests
 * first), so a press landing here already means the field owns input.
 */
public final class TextFieldWidget {

    /**
     * GLFW 3 key codes (glfw3 keys group). ENTER/SPACE mirror
     * {@link ButtonWidget}'s constants — reused values, not new
     * semantics: ENTER submits, SPACE inserts a literal space in a
     * text field (unlike button activation).
     */
    public static final int KEY_ENTER = 257; // GLFW_KEY_ENTER
    public static final int KEY_SPACE = 32; // GLFW_KEY_SPACE
    public static final int KEY_BACKSPACE = 259; // GLFW_KEY_BACKSPACE
    public static final int KEY_RIGHT = 262; // GLFW_KEY_RIGHT
    public static final int KEY_LEFT = 263; // GLFW_KEY_LEFT
    public static final int KEY_HOME = 268; // GLFW_KEY_HOME
    public static final int KEY_END = 269; // GLFW_KEY_END

    private final String actionId;
    private final String placeholderKey;
    private final int maxLength;
    private final float charWidthPx;

    private final StringBuilder text = new StringBuilder();
    private int caret;
    private LayoutBox bounds;
    private boolean focused;

    public TextFieldWidget(String actionId, String placeholderKey,
            int maxLength, float charWidthPx) {
        if (actionId == null || actionId.isEmpty()) {
            throw new IllegalArgumentException("actionId");
        }
        if (placeholderKey == null || placeholderKey.isEmpty()) {
            throw new IllegalArgumentException("placeholderKey");
        }
        if (maxLength <= 0) {
            throw new IllegalArgumentException("maxLength must be > 0");
        }
        if (charWidthPx <= 0) {
            throw new IllegalArgumentException("charWidthPx must be > 0");
        }
        this.actionId = actionId;
        this.placeholderKey = placeholderKey;
        this.maxLength = maxLength;
        this.charWidthPx = charWidthPx;
    }

    public String actionId() {
        return actionId;
    }

    /** The placeholder translation key; the screen renders it when empty. */
    public String placeholderKey() {
        return placeholderKey;
    }

    public int maxLength() {
        return maxLength;
    }

    public String text() {
        return text.toString();
    }

    /** Replaces the content, clamped to {@code maxLength}; caret to end. */
    public void setText(String value) {
        String safe = value == null ? "" : value;
        text.setLength(0);
        text.append(safe, 0, Math.min(safe.length(), maxLength));
        caret = text.length();
    }

    public int caret() {
        return caret;
    }

    public void clear() {
        text.setLength(0);
        caret = 0;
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

    /** Focus only — text is never stolen or cleared by focusing. */
    public void setFocused(boolean focused) {
        this.focused = focused;
    }

    /** What the screen draws: the text, or the placeholder when empty. */
    public String displayText() {
        return text.length() == 0 ? placeholderKey : text.toString();
    }

    /**
     * Inserts a codepoint at the caret. Returns false — leaving the
     * state untouched — for control characters (C0, DEL) or when the
     * insert would exceed {@code maxLength}.
     */
    public boolean charTyped(int codepoint) {
        if (codepoint < 0x20 || codepoint == 0x7F || codepoint > 0x10FFFF) {
            return false;
        }
        if (text.length() >= maxLength) {
            return false;
        }
        text.insert(caret, new String(Character.toChars(codepoint)));
        caret++;
        return true;
    }

    /**
     * Editing keys while focused (§32.13). Returns the action id only
     * for ENTER (submit — the character is never inserted); every
     * other handled key returns null. Unhandled keys change nothing.
     */
    public String keyPressed(int keyCode) {
        if (!focused) {
            return null;
        }
        if (keyCode == KEY_ENTER) {
            return actionId;
        }
        if (keyCode == KEY_SPACE) {
            charTyped(' ');
            return null;
        }
        if (keyCode == KEY_BACKSPACE) {
            if (caret > 0) {
                int cps = Character.charCount(text.codePointBefore(caret));
                text.delete(caret - cps, caret);
                caret -= cps;
            }
            return null;
        }
        if (keyCode == KEY_LEFT) {
            caret = Math.max(0, caret - 1);
            return null;
        }
        if (keyCode == KEY_RIGHT) {
            caret = Math.min(text.length(), caret + 1);
            return null;
        }
        if (keyCode == KEY_HOME) {
            caret = 0;
            return null;
        }
        if (keyCode == KEY_END) {
            caret = text.length();
            return null;
        }
        return null;
    }

    /**
     * Click: takes focus and places the caret by column
     * ({@code round((x - bounds.x) / charWidthPx)}, clamped). With no
     * bounds yet, only focus is taken.
     */
    public void mousePressed(double x, double y) {
        focused = true;
        if (bounds == null) {
            caret = 0;
            return;
        }
        int at = (int) Math.round((x - bounds.x()) / charWidthPx);
        caret = Math.max(0, Math.min(at, text.length()));
    }
}
