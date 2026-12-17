package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * §32.9 onboarding contracts (#166 UI5a): the skippable first-launch
 * overlay (steps, highlight targets, done-once persistence), the
 * once-per-tool first-use hint channel — the shared progressive-
 * disclosure mechanism — and the one-time safe-practice tip.
 */
class OnboardingModelTest {

    @Test
    void stepsAreThreeToFiveAndMatchTheNamedSet() {
        // §32.9 :4353-4354 "three to five steps": enter editor mode,
        // pick a tool, select a region, undo — the named four.
        List<OnboardingModel.Step> steps = OnboardingModel.steps();
        assertTrue(steps.size() >= 3 && steps.size() <= 5,
                "step count must stay in the spec's 3..5 range");
        assertEquals(List.of("editor", "tool", "region", "undo"),
                steps.stream().map(OnboardingModel.Step::id).toList());
        for (OnboardingModel.Step s : steps) {
            assertTrue(s.titleKey().startsWith("delta.ui.onboarding."),
                    "title keys stay in the Delta namespace (§22.7)");
            assertTrue(s.bodyKey().startsWith("delta.ui.onboarding."),
                    "body keys stay in the Delta namespace (§22.7)");
        }
    }

    @Test
    void stepValidationRejectsBadFields() {
        OnboardingModel.Target t = OnboardingModel.Target.RAIL;
        assertThrows(IllegalArgumentException.class,
                () -> new OnboardingModel.Step(null, "a", "b", t));
        assertThrows(IllegalArgumentException.class,
                () -> new OnboardingModel.Step("", "a", "b", t));
        assertThrows(IllegalArgumentException.class,
                () -> new OnboardingModel.Step("id", "", "b", t));
        assertThrows(IllegalArgumentException.class,
                () -> new OnboardingModel.Step("id", "a", null, t));
        assertThrows(IllegalArgumentException.class,
                () -> new OnboardingModel.Step("id", "a", "b", null));
    }

    @Test
    void freshModelStartsClosed() {
        OnboardingModel m = OnboardingModel.fresh();
        assertFalse(m.isOpen());
        assertTrue(m.current().isEmpty());
        assertTrue(m.highlight().isEmpty());
        assertFalse(m.overlayDone());
        assertFalse(m.tipDismissed());
    }

    @Test
    void openWorksOnceAndOnlyWhenNotDone() {
        OnboardingModel m = OnboardingModel.fresh();
        assertTrue(m.open(), "first launch opens the overlay");
        assertTrue(m.isOpen());
        assertFalse(m.open(), "re-opening while open is a no-op");
        m.skip();
        assertFalse(m.open(), "a done overlay never reopens (§32.9 skippable)");
        assertFalse(m.isOpen());
    }

    @Test
    void replayReopensAfterDone() {
        // #167 UI5b (§32.9's help panel "interactive tour"): replay
        // bypasses the first-launch gate — the done state never blocks
        // a user-requested tour.
        OnboardingModel m = OnboardingModel.fresh();
        m.open();
        m.skip();
        assertTrue(m.overlayDone());
        assertTrue(m.replay(), "replay after done opens the overlay");
        assertTrue(m.isOpen());
        assertEquals("editor", m.current().orElseThrow().id());
    }

    @Test
    void replayWhileOpenIsANoOp() {
        OnboardingModel m = OnboardingModel.fresh();
        m.open();
        assertFalse(m.replay(), "replay while open restarts nothing");
        assertEquals("editor", m.current().orElseThrow().id());
    }

    @Test
    void replayWalksToFinishLikeFirstLaunch() {
        // #167: a replayed tour ends like the first one — closed, done;
        // the persisted state never changes through a replay.
        OnboardingModel m = OnboardingModel.fresh();
        m.open();
        m.skip();
        assertTrue(m.replay());
        for (int i = 0; i < OnboardingModel.steps().size(); i++) {
            m.next();
        }
        assertFalse(m.isOpen());
        assertTrue(m.overlayDone());
    }

    @Test
    void walkAdvancesAndBackClampsAtFirst() {
        OnboardingModel m = OnboardingModel.fresh();
        m.open();
        assertEquals("editor", m.current().orElseThrow().id());
        m.next();
        assertEquals("tool", m.current().orElseThrow().id());
        m.next();
        assertEquals("region", m.current().orElseThrow().id());
        m.back();
        assertEquals("tool", m.current().orElseThrow().id());
        m.back();
        assertEquals("editor", m.current().orElseThrow().id());
        m.back();
        assertEquals("editor", m.current().orElseThrow().id(), "clamped");
    }

    @Test
    void nextPastTheLastStepFinishes() {
        OnboardingModel m = OnboardingModel.fresh();
        m.open();
        for (int i = 0; i < OnboardingModel.steps().size(); i++) {
            m.next();
        }
        assertFalse(m.isOpen(), "the walk ends closed — no stuck-open state");
        assertTrue(m.overlayDone());
        assertTrue(m.current().isEmpty());
    }

    @Test
    void skipMarksDoneAndCloses() {
        OnboardingModel m = OnboardingModel.fresh();
        m.open();
        m.next();
        m.skip();
        assertFalse(m.isOpen());
        assertTrue(m.overlayDone());
    }

    @Test
    void highlightFollowsTheCurrentStep() {
        OnboardingModel m = OnboardingModel.fresh();
        m.open();
        assertEquals(Optional.of(OnboardingModel.Target.TOPBAR), m.highlight());
        m.next();
        assertEquals(Optional.of(OnboardingModel.Target.RAIL), m.highlight());
        m.next();
        assertEquals(Optional.of(OnboardingModel.Target.VIEWPORT), m.highlight());
        m.next();
        assertEquals(Optional.of(OnboardingModel.Target.HINTBAR), m.highlight());
    }

    @Test
    void firstUseFiresOncePerTool() {
        OnboardingModel m = OnboardingModel.fresh();
        assertTrue(m.firstUse("fill"));
        m.markSeen("fill");
        assertFalse(m.firstUse("fill"), "exactly once per tool (§32.9 :4355)");
        assertTrue(m.firstUse("select"), "other tools are unaffected");
        assertFalse(m.firstUse(null));
        assertFalse(m.firstUse(""));
    }

    @Test
    void seenChannelIsKeyGeneric() {
        // The progressive-disclosure mechanism (§32.9 :4379-4381): the
        // channel is once-per-KEY — contextual features (mask editor,
        // layers, symmetry) push their hint keys through the same path.
        OnboardingModel m = OnboardingModel.fresh();
        assertTrue(m.firstUse("ctx.mask_editor"));
        m.markSeen("ctx.mask_editor");
        assertFalse(m.firstUse("ctx.mask_editor"));
    }

    @Test
    void tipIsEligibleOnlyAfterTheOverlayAndOnlyOnce() {
        OnboardingModel m = OnboardingModel.fresh();
        assertFalse(m.shouldShowTip(), "not before the overlay is done");
        m.open();
        assertFalse(m.shouldShowTip());
        m.skip();
        assertTrue(m.shouldShowTip());
        m.dismissTip();
        assertFalse(m.shouldShowTip(), "shown once, persisted (§32.9 :4377)");
        assertTrue(m.tipDismissed());
    }

    @Test
    void stateRoundTripPreservesEverything() {
        OnboardingModel m = OnboardingModel.fresh();
        m.open();
        m.next();
        m.markSeen("fill");
        m.markSeen("select");
        m.finish();
        m.dismissTip();
        OnboardingState state = m.toState();
        assertTrue(state.overlayDone());
        assertTrue(state.tipDismissed());
        assertEquals(Set.of("fill", "select"), state.seenHints());

        OnboardingModel restored = new OnboardingModel(state);
        assertTrue(restored.overlayDone());
        assertTrue(restored.tipDismissed());
        assertFalse(restored.firstUse("fill"));
        assertTrue(restored.firstUse("brush"));
        assertFalse(restored.open(), "a restored done overlay stays closed");
        assertEquals(List.of("fill", "select"), state.seenHintsSorted(),
                "wire order is stable");
    }

    @Test
    void stateCopiesDefensively() {
        OnboardingState state = new OnboardingState(false, false, null);
        assertEquals(Set.of(), state.seenHints());
        Set<String> mutable = new java.util.HashSet<>();
        mutable.add("fill");
        OnboardingState copy = new OnboardingState(false, false, mutable);
        mutable.add("select");
        assertEquals(Set.of("fill"), copy.seenHints(), "the record is immutable");
    }
}
