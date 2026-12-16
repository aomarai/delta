package com.aomarai.delta.client.ui.tokens;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The WCAG math the §32.13 acceptance criteria and the CI contrast
 * check are built on — structural properties plus measured anchors
 * (the anchor values were computed with an independent implementation
 * before the palettes were frozen, L78).
 */
class ContrastTest {

    private static int argb(String hex) {
        return (int) (0xFF000000L | Long.parseLong(hex, 16));
    }

    @Test
    void blackOnWhiteIsTheMaximum() {
        assertEquals(21.0, Contrast.contrastRatio(argb("000000"), argb("FFFFFF")),
                1e-9);
    }

    @Test
    void identicalColorsAreOne() {
        assertEquals(1.0, Contrast.contrastRatio(argb("3A3E46"), argb("3A3E46")), 1e-9);
    }

    @Test
    void ratioIsOrderIndependent() {
        double a = Contrast.contrastRatio(argb("4C8DF5"), argb("17181C"));
        double b = Contrast.contrastRatio(argb("17181C"), argb("4C8DF5"));
        assertEquals(a, b, 1e-12);
    }

    @Test
    void knownPairAnchors() {
        // Computed with an independent WCAG implementation when the
        // palettes were frozen (2026-12-16, pre-commit measurement).
        double lightDisabled = Contrast.contrastRatio(argb("767B84"), argb("EFEFF1"));
        assertTrue(lightDisabled > 3.6 && lightDisabled < 3.8,
                "expected ~3.7, got " + lightDisabled);
        double darkText = Contrast.contrastRatio(argb("EDEDEF"), argb("17181C"));
        assertTrue(darkText > 15.0 && darkText < 15.4,
                "expected ~15.2, got " + darkText);
    }

    @Test
    void luminanceIsMonotonicInChannelValue() {
        assertTrue(Contrast.relativeLuminance(argb("FFFFFF"))
                > Contrast.relativeLuminance(argb("808080")));
        assertTrue(Contrast.relativeLuminance(argb("808080"))
                > Contrast.relativeLuminance(argb("000000")));
        assertEquals(0.0, Contrast.relativeLuminance(argb("000000")), 1e-12);
    }

    @Test
    void alphaIsIgnoredByContract() {
        // Tokens are opaque-only by schema; a non-opaque int still
        // computes from its RGB channels (documented behavior).
        assertEquals(Contrast.contrastRatio(0x12345678, argb("000000")),
                Contrast.contrastRatio(0xFF345678, argb("000000")), 1e-12);
    }
}
