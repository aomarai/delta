package com.aomarai.delta.client.ui.tokens;

/**
 * WCAG 2.x contrast math for the §32.13 accessibility acceptance
 * criteria: normal text ≥ 4.5:1, large text and meaningful UI components
 * ≥ 3:1, visible focus indicator ≥ 3:1 against its surroundings.
 *
 * <p>Pure function of {@code 0xFFRRGGBB} ints — the same math the CI
 * contrast check runs against the design tokens (§32.13 "checked
 * automatically from the design tokens in CI"; §32.19 CI additions).
 */
public final class Contrast {

    /** §32.13: normal text target. */
    public static final double TEXT_NORMAL = 4.5;
    /** §32.13: large text and meaningful UI components target. */
    public static final double TEXT_LARGE_AND_COMPONENTS = 3.0;
    /** §32.13: visible focus indicator target. */
    public static final double FOCUS_INDICATOR = 3.0;

    private Contrast() {}

    /**
     * WCAG relative luminance of an sRGB color. Alpha is ignored —
     * tokens carry opaque colors only (the codec rejects anything else).
     */
    public static double relativeLuminance(int argb) {
        double r = channel(((argb >> 16) & 0xFF) / 255.0);
        double g = channel(((argb >> 8) & 0xFF) / 255.0);
        double b = channel((argb & 0xFF) / 255.0);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    /** WCAG contrast ratio, always ≥ 1 and ≤ 21 regardless of order. */
    public static double contrastRatio(int a, int b) {
        double la = relativeLuminance(a);
        double lb = relativeLuminance(b);
        double lighter = Math.max(la, lb);
        double darker = Math.min(la, lb);
        return (lighter + 0.05) / (darker + 0.05);
    }

    private static double channel(double c) {
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }
}
