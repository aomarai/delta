package com.aomarai.delta.client.preview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The §26.2 pattern-mode cue math (AGENTS L192; #117 item 3): the dark
 * tone derives from the configured tint by alpha only — hue stays the
 * player's — and the world-locked parity is pure integer arithmetic
 * that stays consistent at negative coordinates.
 */
class PatternTintTest {

    @Test
    void darkScalesAlphaAndKeepsHue() {
        // Default tint 0x6638B6FF: alpha 102 → 35 (35%), RGB untouched.
        assertEquals(0x2338B6FF, PatternTint.dark(0x6638B6FF));
        assertEquals(0x59FFFFFF, PatternTint.dark(0xFFFFFFFF)); // 255 → 89, RGB kept
    }

    @Test
    void darkClampsToAVisibleCell() {
        // Alpha 0 would read as a hole, not a dark cell: clamp to 1.
        assertEquals(0x01FFFFFF, PatternTint.dark(0x00FFFFFF));
        assertEquals(0x01FFFFFF, PatternTint.dark(0x01FFFFFF)); // 1 → 0 → 1
    }

    @Test
    void darkIsPureAndDeterministic() {
        assertEquals(PatternTint.dark(0x6638B6FF), PatternTint.dark(0x6638B6FF));
    }

    @Test
    void parityIsOddMeansDark() {
        assertFalse(PatternTint.isDark(0L));
        assertTrue(PatternTint.isDark(1L));
        assertTrue(PatternTint.isDark(-3L), "odd negatives stay odd (two's complement)");
        assertFalse(PatternTint.isDark(-4L));
    }

    @Test
    void expandTilesCellsAndTruncatesAtTheLimit() {
        GhostQuad quad = new GhostQuad(0, 63, 0, GhostDirection.UP, 2, 1);
        int light = 0x6638B6FF;
        int dark = PatternTint.dark(light);

        // Full tiling: a 2×1 quad → 4×2 cells, j-outer/i-inner order.
        PatternTint.Expansion full = PatternTint.expand(List.of(quad), light, 100);
        assertEquals(8, full.cells());
        assertEquals(96, full.vertices().length);
        assertEquals(32, full.colors().length);
        assertEquals(light, full.colors()[0], "cell (0,0)");
        assertEquals(dark, full.colors()[4], "cell (1,0)");
        assertEquals(light, full.colors()[8], "cell (2,0)");
        assertEquals(dark, full.colors()[12], "cell (3,0)");
        float[] v = full.vertices();
        assertEquals(1.5f, v[36], "cell (3,0) anchors at x = 3 × 0.5");
        assertEquals(64f, v[37]);
        assertEquals(0f, v[38]);

        // Truncation: the caller's degrade signal is the limit itself.
        PatternTint.Expansion cut = PatternTint.expand(List.of(quad), light, 3);
        assertEquals(3, cut.cells());
        assertEquals(36, cut.vertices().length);
        assertEquals(12, cut.colors().length);

        // No room → empty, never throws.
        PatternTint.Expansion none = PatternTint.expand(List.of(quad), light, 0);
        assertEquals(0, none.cells());
        assertEquals(0, none.vertices().length);
    }

    @Test
    void parityStaysConsistentAtNegativeCoordinates() {
        // WEST at (-5,63,0): anchor (-5,63,0), U=+Z, V=+Y → parity sum
        // 116 + i + j; each +1 step along U or V flips the tone.
        GhostQuad quad = new GhostQuad(-5, 63, 0, GhostDirection.WEST, 1, 1);
        PatternTint.Expansion exp = PatternTint.expand(List.of(quad), 0x6638B6FF, 100);
        int light = 0x6638B6FF;
        int dark = PatternTint.dark(light);
        assertEquals(light, exp.colors()[0], "cell (0,0)");
        assertEquals(dark, exp.colors()[4], "cell (1,0): pz +1");
        assertEquals(dark, exp.colors()[8], "cell (0,1): py +1");
        assertEquals(light, exp.colors()[12], "cell (1,1): both +1");
    }
}
