package com.aomarai.delta.client.ui.shell;

import java.util.List;
import java.util.Set;

/**
 * The persisted onboarding state (§32.9 "the UI teaches itself", #166
 * UI5a): whether the first-launch overlay ran (completed OR skipped —
 * either way it never opens again), whether the one-time safe-practice
 * tip has been shown, and the tool ids whose first-use hint already
 * fired.
 *
 * <p>Pure immutable data. The codec parses it ADDITIVELY and leniently
 * (absent OR wrong-typed reads as {@link #fresh()}) — the same
 * pre-feature-document compatibility path every settings field since
 * #162 follows, so a pre-#166 version-1 document loads with no
 * migration and the wire version stays 1.
 */
public record OnboardingState(boolean overlayDone, boolean tipDismissed,
        Set<String> seenHints) {

    public OnboardingState {
        seenHints = seenHints == null ? Set.of() : Set.copyOf(seenHints);
    }

    /** The fresh state: nothing seen, nothing done, tip still to show. */
    public static OnboardingState fresh() {
        return new OnboardingState(false, false, Set.of());
    }

    /** The seen-hint ids in a stable order (wire serialization, L74-safe). */
    public List<String> seenHintsSorted() {
        return seenHints.stream().sorted().toList();
    }
}
