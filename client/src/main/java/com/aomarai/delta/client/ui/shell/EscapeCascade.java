package com.aomarai.delta.client.ui.shell;

/**
 * The consistent-cancel cascade of §32.6: "Escape cancels the current
 * gesture, then clears the tool's pending state, then (if nothing is
 * pending) leaves the tool for the neutral cursor. It never closes the
 * editor unexpectedly."
 *
 * <p>Pure state machine: {@link #next} advances one stage per Escape
 * press and saturates at {@link Stage#NEUTRAL} (further presses are
 * no-ops — exiting the editor is the mode toggle's job, §32.3, never
 * Escape). {@link #closesEditor} pins the never-close property as an
 * executable fact.
 */
public final class EscapeCascade {

    /** Cascade stages, in press order. */
    public enum Stage {
        /** A world gesture is in flight (drag, gizmo): cancel it. */
        GESTURE,
        /** The tool holds pending state (parameters, pre-target): clear it. */
        TOOL_PENDING,
        /** A tool is active: leave it for the neutral cursor. */
        TOOL_ACTIVE,
        /** Nothing pending: Escape does nothing more (never closes). */
        NEUTRAL
    }

    private EscapeCascade() {}

    /** One Escape press advances the cascade; NEUTRAL saturates. */
    public static Stage next(Stage current) {
        int ordinal = current.ordinal() + 1;
        return ordinal >= Stage.NEUTRAL.ordinal() ? Stage.NEUTRAL : Stage.values()[ordinal];
    }

    /**
     * The stage Escape starts from, given the session facts: the first
     * pending layer wins (§32.6 order: gesture → pending → tool).
     */
    public static Stage entryFor(boolean gesturePending, boolean toolStatePending,
            boolean toolActive) {
        if (gesturePending) {
            return Stage.GESTURE;
        }
        if (toolStatePending) {
            return Stage.TOOL_PENDING;
        }
        if (toolActive) {
            return Stage.TOOL_ACTIVE;
        }
        return Stage.NEUTRAL;
    }

    /** The §32.6 property, executable: no cascade stage closes the editor. */
    public static boolean closesEditor() {
        return false;
    }
}
