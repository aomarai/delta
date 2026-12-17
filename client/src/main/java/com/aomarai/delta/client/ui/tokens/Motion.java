package com.aomarai.delta.client.ui.tokens;

/**
 * §32.13 "motion and flashing" (#168 UI5c): the reduce-motion setting
 * and the sub-3-Hz flash audit. Pure.
 *
 * <p>The shell's ONLY clock-driven visual motion is the busy-dot
 * phase cycle — 400 ms per phase = 2.5 Hz, below the 3 Hz ceiling
 * ({@link #dotFlashHz()}). Everything else is state-driven: hint
 * fades step on use counts, toasts and statuses TTL, dialogs open
 * instantly (no popup easing exists yet; the Effects tokens carry
 * {@code motionMs}/{@code motionReduceMs} for any timed motion that
 * lands later). Under reduce-motion the dot freezes on its first
 * phase — a static indicator, no flash at all.
 */
public final class Motion {

    /** 400 ms per dot phase → 2.5 Hz (< 3 Hz, §32.13). */
    public static final long DOT_PHASE_NANOS = 400_000_000L;

    /** The phase cycle length (power of two — the index is a mask). */
    public static final int DOT_PHASES = 4;

    private Motion() {}

    /**
     * The busy-dot phase index for a nanoTime reading: 0 while
     * reduce-motion is set (frozen — the §32.13 setting collapses the
     * cycle), otherwise the cycling index in {@code [0, DOT_PHASES)}.
     */
    public static int dotPhaseIndex(long nanoTime, boolean reduceMotion) {
        return reduceMotion
                ? 0
                : (int) ((nanoTime / DOT_PHASE_NANOS) & (DOT_PHASES - 1L));
    }

    /** The flash rate of the full dot cycle — audited below 3 Hz. */
    public static double dotFlashHz() {
        return 1_000_000_000d / DOT_PHASE_NANOS;
    }
}
