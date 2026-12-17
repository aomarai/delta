package com.aomarai.delta.client.ui.tokens;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * §32.13 text-scaling metrics (#168 UI5c): the reflow hook is pure, so
 * the scale arithmetic is unit-tested — identity at 100%, doubling at
 * 200%, the 75% floor, the §32.13 hit-target floor that never scales
 * below 24, and the pass-through of colors/effects (contrast is a
 * property of the tokens, not of the scale).
 */
class UiScaleTest {

    private static TokenTheme sample() {
        return ThemeStore.loadBundled("dark");
    }

    @Test
    void identityAtHundredPercent() {
        TokenTheme base = sample();
        TokenTheme scaled = UiScale.theme(base, 100);
        assertEquals(base.spacing(), scaled.spacing());
        assertEquals(base.typography(), scaled.typography());
        assertSame(base.colors(), scaled.colors());
        assertSame(base.effects(), scaled.effects());
        assertEquals(base.name(), scaled.name());
    }

    @Test
    void twoHundredPercentDoublesMetrics() {
        TokenTheme base = sample();
        TokenTheme.Spacing s = base.spacing();
        TokenTheme.Spacing scaled = UiScale.theme(base, 200).spacing();
        assertEquals(s.rowHeight() * 2, scaled.rowHeight());
        assertEquals(s.pad8() * 2, scaled.pad8());
        assertEquals(s.controlMin() * 2, scaled.controlMin());
    }

    @Test
    void seventyFivePercentShrinksButNeverBelowTheHitFloor() {
        TokenTheme.Spacing s = UiScale.theme(sample(), 75).spacing();
        assertTrue(s.rowHeight() >= 1);
        assertTrue(s.rowHeight() < sample().spacing().rowHeight());
        // §32.13: the hit-target floor is a FLOOR, not a size — 24 at
        // 75% of a 24-px token, never less.
        assertEquals(24, s.controlMin());
    }

    @Test
    void typographyScalesWithTheFactor() {
        TokenTheme.Typography t = UiScale.theme(sample(), 200).typography();
        assertEquals(sample().typography().body() * 2, t.body());
        assertEquals(sample().typography().title() * 2, t.title());
    }

    @Test
    void outOfWindowPercentagesClamp() {
        assertEquals(0.75f, UiScale.factor(50), 0.0001f);
        assertEquals(2f, UiScale.factor(300), 0.0001f);
        assertEquals(1.5f, UiScale.factor(150), 0.0001f);
    }
}
