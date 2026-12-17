package com.aomarai.delta.client.ui.shell;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The onboarding state machine (§32.9 "the UI teaches itself", #166
 * UI5a): the skippable first-launch overlay — four steps, exactly the
 * set :4353-4354 names (enter editor mode, pick a tool, select a
 * region, undo; the spec's range is "three to five") — each step
 * highlighting a REAL UI element (:4354), the once-per-tool first-use
 * hint channel (:4355-4356 "learning by doing ... no wall-of-text
 * tutorials"), and the one-time safe-practice tip (:4377-4378).
 *
 * <p>Pure (zero MC imports), unit-tested. Persistence is the caller's:
 * {@link #toState()} snapshots into the config record and the screen
 * saves on every transition. The first-use channel is ALSO the
 * progressive-disclosure MECHANISM (§32.9 :4379-4381 — the mechanism
 * ships now, contextual content lands with its feature: mask editor,
 * layers, symmetry): {@link #firstUse}/{@link #markSeen} are the
 * shared once-per-key channel, not a tool-specific hack — a contextual
 * feature pushes its hint key through the same path.
 */
public final class OnboardingModel {

    /** What a step highlights (§32.9 "highlights the real UI element"). */
    public enum Target { TOPBAR, RAIL, VIEWPORT, HINTBAR }

    /** One overlay step: id + text keys (§22.7/§32.14) + highlight target. */
    public record Step(String id, String titleKey, String bodyKey, Target target) {
        public Step {
            if (id == null || id.isEmpty() || titleKey == null
                    || titleKey.isEmpty() || bodyKey == null
                    || bodyKey.isEmpty() || target == null) {
                throw new IllegalArgumentException("step fields");
            }
        }
    }

    /** The named step set (§32.9 :4353-4354); ids are stable for tests. */
    private static final List<Step> STEPS = List.of(
            new Step("editor", "delta.ui.onboarding.step.editor.title",
                    "delta.ui.onboarding.step.editor.body", Target.TOPBAR),
            new Step("tool", "delta.ui.onboarding.step.tool.title",
                    "delta.ui.onboarding.step.tool.body", Target.RAIL),
            new Step("region", "delta.ui.onboarding.step.region.title",
                    "delta.ui.onboarding.step.region.body", Target.VIEWPORT),
            new Step("undo", "delta.ui.onboarding.step.undo.title",
                    "delta.ui.onboarding.step.undo.body", Target.HINTBAR));

    private boolean overlayDone;
    private boolean tipDismissed;
    private final Set<String> seenHints;
    /** The open step index; -1 = closed (the structural no-stuck-open state). */
    private int stepIndex = -1;

    public OnboardingModel(OnboardingState state) {
        this(state.overlayDone(), state.tipDismissed(), state.seenHints());
    }

    private OnboardingModel(boolean overlayDone, boolean tipDismissed,
            Set<String> seenHints) {
        this.overlayDone = overlayDone;
        this.tipDismissed = tipDismissed;
        this.seenHints = new HashSet<>(seenHints);
    }

    /** The fresh model: overlay pending, tip pending, nothing seen. */
    public static OnboardingModel fresh() {
        return new OnboardingModel(OnboardingState.fresh());
    }

    /** The step list — immutable; ids assertable by tests. */
    public static List<Step> steps() {
        return STEPS;
    }

    /** Open the overlay if it never ran (§32.9 first launch); else false. */
    public boolean open() {
        if (overlayDone || stepIndex >= 0) {
            return false;
        }
        stepIndex = 0;
        return true;
    }

    /**
     * Replay from Help (§32.9's help panel "interactive tour", #167):
     * allowed EVEN after the overlay ran once — {@link #open()} is the
     * first-launch gate, replay() is the user asking for the tour
     * again. Skipping/finishing the replay keeps overlayDone true.
     */
    public boolean replay() {
        if (stepIndex >= 0) {
            return false;
        }
        stepIndex = 0;
        return true;
    }

    public boolean isOpen() {
        return stepIndex >= 0;
    }

    public Optional<Step> current() {
        return stepIndex >= 0 && stepIndex < STEPS.size()
                ? Optional.of(STEPS.get(stepIndex))
                : Optional.empty();
    }

    /** The highlight target of the open step (§32.9 :4354). */
    public Optional<Target> highlight() {
        return current().map(Step::target);
    }

    /** Advance one step; advancing PAST the last finishes the overlay. */
    public void next() {
        if (stepIndex < 0) {
            return;
        }
        if (stepIndex + 1 >= STEPS.size()) {
            finish();
            return;
        }
        stepIndex++;
    }

    /** Back one step; the first step stays (clamped, never wraps). */
    public void back() {
        if (stepIndex > 0) {
            stepIndex--;
        }
    }

    /** Skip (§32.9 "skippable"): done and closed — never reopens. */
    public void skip() {
        stepIndex = -1;
        overlayDone = true;
    }

    /** Finish the walk: done and closed. */
    public void finish() {
        stepIndex = -1;
        overlayDone = true;
    }

    public boolean overlayDone() {
        return overlayDone;
    }

    /**
     * The safe-practice tip (§32.9 :4377-4378): eligible once the
     * overlay is done and never shown. The screen shows it as ONE
     * status line and dismisses it — the status channel is transient
     * by design, which IS the dismissal (persisted).
     */
    public boolean shouldShowTip() {
        return overlayDone && !tipDismissed;
    }

    public void dismissTip() {
        tipDismissed = true;
    }

    public boolean tipDismissed() {
        return tipDismissed;
    }

    /** Learning by doing (:4355): has this tool's one-line hint fired? */
    public boolean firstUse(String toolId) {
        return toolId != null && !toolId.isEmpty() && !seenHints.contains(toolId);
    }

    /** Mark a hint key seen (tool ids AND future contextual keys). */
    public void markSeen(String key) {
        if (key != null && !key.isEmpty()) {
            seenHints.add(key);
        }
    }

    public Set<String> seenHints() {
        return Set.copyOf(seenHints);
    }

    /** The persistence snapshot for the config record. */
    public OnboardingState toState() {
        return new OnboardingState(overlayDone, tipDismissed, seenHints);
    }
}
