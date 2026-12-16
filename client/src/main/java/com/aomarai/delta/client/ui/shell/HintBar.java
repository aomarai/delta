package com.aomarai.delta.client.ui.shell;

import java.util.ArrayList;
import java.util.List;

/**
 * The hint bar model (§32.6 "the bottom bar always states the current
 * mouse and key actions for the active tool. Hints change as modifier
 * keys are pressed. Hints fade for experienced users after repeated
 * successful use, and can be pinned"; §32.4 bottom row).
 *
 * <p>Pure: {@link #hintsFor} composes the row from session facts
 * (tool, modifiers, axis lock, scroll target); {@link Fade} is the
 * fade/pin state machine. Labels are translation keys (§32.14); key
 * labels are display tokens the game-facing layer formats ("Esc",
 * "LMB", "Shift").
 */
public final class HintBar {

    /** One hint segment: a translatable text plus an optional key token. */
    public record Hint(String textKey, String keyLabel) {}

    private HintBar() {}

    /**
     * The hint row for the current session facts, in display order:
     * tool line, selection-mode indicator (only while a selection
     * modifier is held — §32.6 "the current mode is shown ... in the
     * hint bar"), axis lock, scroll target, confirm, cancel.
     */
    public static List<Hint> hintsFor(String activeToolId, boolean shiftHeld,
            boolean ctrlHeld, String axisLock, String scrollTarget) {
        List<Hint> hints = new ArrayList<>();
        hints.add(new Hint("delta.ui.hint.tool."
                + (activeToolId == null ? "neutral" : activeToolId), null));
        if (shiftHeld && ctrlHeld) {
            hints.add(new Hint("delta.ui.hint.mode_intersect", "Shift+Ctrl"));
        } else if (shiftHeld) {
            hints.add(new Hint("delta.ui.hint.mode_add", "Shift"));
        } else if (ctrlHeld) {
            hints.add(new Hint("delta.ui.hint.mode_subtract", "Ctrl"));
        }
        if (axisLock != null && !axisLock.isEmpty()) {
            hints.add(new Hint("delta.ui.hint.axis_locked", axisLock));
        }
        if (scrollTarget != null && !scrollTarget.isEmpty()) {
            hints.add(new Hint("delta.ui.hint.scroll_controls", scrollTarget));
        }
        hints.add(new Hint("delta.ui.hint.confirm", "RMB"));
        hints.add(new Hint("delta.ui.hint.cancel", "Esc"));
        return List.copyOf(hints);
    }

    /**
     * The fade state machine (§32.6): hints fade after
     * {@code fadeAfter} repeated successful uses, come back on any
     * hint-content change (tool/modifier switch) and never fade while
     * pinned. {@link #alphaPercent} drives the render-side fade so
     * reduce-motion users get instant states via the same numbers.
     */
    public static final class Fade {

        /** Successful uses before the fade starts (tunable constant). */
        public static final int DEFAULT_FADE_AFTER = 10;
        /** Alpha steps between full and gone (25% each). */
        private static final int ALPHA_STEP = 25;

        private int successes;
        private final int fadeAfter;
        private boolean pinned;

        public Fade() {
            this(DEFAULT_FADE_AFTER);
        }

        public Fade(int fadeAfter) {
            if (fadeAfter < 1) {
                throw new IllegalArgumentException("fadeAfter must be >= 1");
            }
            this.fadeAfter = fadeAfter;
        }

        /** One successful use of the current tool (§32.6 "repeated successful use"). */
        public void onSuccess() {
            successes++;
        }

        /** The hint content changed (tool/modifier switch): fade restarts. */
        public void onHintChange() {
            successes = 0;
        }

        public void setPinned(boolean value) {
            pinned = value;
        }

        public boolean isPinned() {
            return pinned;
        }

        /**
         * Whether the bar draws at all: pinned rows never fade (§32.6
         * "can be pinned"), the rest fade with the alpha steps — gone
         * exactly when the alpha hits zero.
         */
        public boolean visible() {
            return alphaPercent() > 0;
        }

        /** Render opacity in percent: 100 until the fade starts, then steps down. */
        public int alphaPercent() {
            if (pinned || successes < fadeAfter) {
                return 100;
            }
            int over = successes - fadeAfter + 1;
            return Math.max(0, 100 - ALPHA_STEP * over);
        }
    }
}
