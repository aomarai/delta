package com.aomarai.delta.client.ui.tokens;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * §32.13 motion audit (#168 UI5c): the busy-dot cycle is the shell's
 * only clock-driven motion — 400 ms per phase keeps it at 2.5 Hz
 * (below the 3 Hz flash ceiling), and reduce-motion freezes it on
 * phase 0 (a static indicator).
 */
class MotionTest {

    @Test
    void dotCycleStaysBelowTheFlashCeiling() {
        assertTrue(Motion.dotFlashHz() < 3.0, "flash rate: " + Motion.dotFlashHz());
        assertEquals(2.5, Motion.dotFlashHz(), 0.0001);
    }

    @Test
    void phaseIndexStaysInRangeAndCycles() {
        for (int i = 0; i < 40; i++) {
            int idx = Motion.dotPhaseIndex(i * 400_000_000L, false);
            assertTrue(idx >= 0 && idx < Motion.DOT_PHASES, "idx=" + idx);
            assertEquals(i % Motion.DOT_PHASES, idx);
        }
    }

    @Test
    void reduceMotionFreezesThePhase() {
        for (int i = 0; i < 40; i++) {
            assertEquals(0, Motion.dotPhaseIndex(i * 400_000_000L, true));
        }
        assertEquals(0, Motion.dotPhaseIndex(Long.MAX_VALUE / 2, true));
    }
}
