package com.aomarai.delta.client.ui.input;

/**
 * The §32.15 input-system rules, as pure predicates: viewport mode
 * (mouse captured for looking and tools) versus UI mode (free cursor),
 * when the cursor is released, and text-field typing priority.
 *
 * <p>The rules are documented in {@code docs/ui-input-rules.md} (the
 * acceptance artifact for #148) and unit-tested here headlessly; the
 * game-facing wiring in {@code ToolkitSpikeScreen} feeds them real
 * screen events. Keeping the decisions pure is what makes the
 * "error-prone" mouse-capture switching of §32.20 testable at all.
 */
public final class InputRules {

    private InputRules() {}

    /** True while the mouse is captured for looking/tools (no free cursor). */
    public static boolean isMouseCaptured(Mode mode) {
        return mode == Mode.VIEWPORT;
    }

    /**
     * Opening any screen with interactive content switches to UI mode —
     * the free cursor takes over (§32.15 "distinguish viewport mode …
     * from UI mode").
     */
    public static Mode onScreenOpened(Mode current) {
        return Mode.UI;
    }

    /**
     * Closing the last screen returns to viewport mode. While another
     * screen stays open (stack), UI mode holds.
     */
    public static Mode onScreenClosed(Mode current, int screensOpenAfterClose) {
        return screensOpenAfterClose > 0 ? Mode.UI : Mode.VIEWPORT;
    }

    /**
     * A click that lands on no UI box while in UI mode stays in UI mode:
     * click-through to the viewport is a settings choice (UI1+), never an
     * implicit mode flip (§32.15 "clear rules for when the cursor is
     * released").
     */
    public static Mode onMissClick(Mode current) {
        return current;
    }

    /**
     * Text-field priority (§32.15 "text fields take priority for
     * typing"): while a text field holds focus, character input goes to
     * it — keybinds do not fire on typing keys.
     */
    public static boolean typingGoesToFocusedField(boolean focusedTextField) {
        return focusedTextField;
    }
}
