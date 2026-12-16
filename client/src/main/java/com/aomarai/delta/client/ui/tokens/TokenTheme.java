package com.aomarai.delta.client.ui.tokens;

/**
 * A compiled theme object (§32.15 "design tokens in a data file compiled
 * into a theme object"; §32.5 token groups). Dark (default), light and
 * high-contrast themes share these token NAMES (§32.13) — only the values
 * differ.
 *
 * <p>All sizes are logical pixels (§32.15 "logical pixels × GUI scale");
 * all colors are {@code 0xFFRRGGBB} ints. Pure data: no Minecraft
 * imports, headless-constructible, immutable.
 */
public record TokenTheme(String name, Colors colors, Typography typography,
        Spacing spacing, Effects effects) {

    /**
     * §32.5 color token group: dark neutral surfaces in three elevation
     * steps, one accent, semantic add/remove/change/info families, text
     * roles, focus indicator and hairline border.
     */
    public record Colors(int surface0, int surface1, int surface2,
            int accent, int accentText,
            int add, int remove, int change, int info,
            int textPrimary, int textSecondary, int textDisabled,
            int focus, int border) {}

    /** §32.5 typography: three-to-four sizes only. */
    public record Typography(int caption, int body, int subhead, int title) {}

    /**
     * §32.5 spacing and layout: a 4-pixel base grid, consistent paddings,
     * fixed row heights so panels align. {@code controlMin} is the §32.13
     * hit-target floor (24 logical px minimum, 32 preferred).
     */
    public record Spacing(int baseGrid, int pad4, int pad8, int pad12,
            int pad16, int rowHeight, int controlMin) {}

    /**
     * §32.5 effects: small corner radius, hairline borders, soft shadows
     * for floating windows, motion 120–200 ms (the reduce-motion setting
     * collapses it — §32.13 "motion and flashing").
     */
    public record Effects(int cornerRadius, int hairline, int shadow,
            int motionMs, int motionReduceMs) {}
}
