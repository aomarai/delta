package com.aomarai.delta.client.ui.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The truncation contract (#170 UI4 follow-up): fitting text passes
 * through untouched, overflowing text drops code points from the end,
 * the ellipsis never overflows the budget, and a surrogate half is
 * never the cut. Pure JVM — fake width function, no Minecraft (§21.9).
 */
class TextFitTest {

    /** One unit per UTF-16 code unit — the fake width function. */
    private static final java.util.function.ToIntFunction<String> UNIT = String::length;

    @Test
    void fittingTextPassesThroughUnchanged() {
        assertEquals("abc", TextFit.fit("abc", UNIT, 3, "…"));
        assertEquals("abcd", TextFit.fit("abcd", UNIT, 10, "…"));
        assertEquals("", TextFit.fit("", UNIT, 10, "…"));
        assertEquals("", TextFit.fit(null, UNIT, 10, "…"));
    }

    @Test
    void overflowingTextDropsFromTheEndUntilTheEllipsisFits() {
        // 10-char text in a 9 budget with a 1-wide ellipsis: keep 8.
        assertEquals("abcdefgh…", TextFit.fit("abcdefghij", UNIT, 9, "…"));
        // The kept prefix plus marker measures within the budget.
        String truncated = TextFit.fit("the quick brown fox", UNIT, 8, "...");
        assertTrue(truncated.endsWith("..."));
        assertTrue(truncated.length() <= 8);
        assertEquals("the q...", truncated);
    }

    @Test
    void aBudgetBelowTheEllipsisYieldsNothing() {
        assertEquals("", TextFit.fit("abcdefghij", UNIT, 0, "…"));
        assertEquals("", TextFit.fit("abcdefghij", UNIT, -5, "…"));
    }

    @Test
    void truncationNeverSplitsASurrogatePair() {
        // Width counts code points: "a😀b" is 3, budget 2.
        String text = "a😀b";
        String out = TextFit.fit(text,
                s -> s.codePointCount(0, s.length()), 2, "…");
        assertEquals("a…", out);
        assertFalse(Character.isHighSurrogate(out.charAt(out.length() - 1)));
    }
}
