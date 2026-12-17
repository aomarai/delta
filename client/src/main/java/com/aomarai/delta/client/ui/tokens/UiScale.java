package com.aomarai.delta.client.ui.tokens;

/**
 * §32.13 "text scaling" application hook (#168 UI5c): UI text and
 * controls scale from roughly 75 to 200 percent — independent of the
 * game's GUI scale — "with layouts that reflow rather than clip".
 * Pure: a theme plus a percentage in, a scaled theme out. The screen
 * derives its ACTIVE theme through here, so every layout site (which
 * reads {@code theme.spacing()}) reflows with ONE substitution, and
 * the glyph seam scales the same factor at draw time.
 *
 * <p>The hit-target floor is a spec floor, not a size: {@code
 * controlMin} never scales below 24 logical px (§32.13), whatever the
 * percentage — at 75% the visual rows shrink but the hit floor holds.
 */
public final class UiScale {

    /** §32.13 bounds (mirrors ShellConfig.MIN/MAX_TEXT_SCALE, the config clamp). */
    public static final int MIN_PCT = 75;
    public static final int MAX_PCT = 200;

    private UiScale() {}

    /** The percentage clamped to the §32.13 window, as a draw factor. */
    public static float factor(int pct) {
        int clamped = pct < MIN_PCT ? MIN_PCT : (pct > MAX_PCT ? MAX_PCT : pct);
        return clamped / 100f;
    }

    /**
     * A theme with spacing + typography scaled by {@code pct}; colors
     * and effects ride through untouched (contrast is a property of
     * the tokens, not of the scale — the ui-token-contrast audit
     * stays valid at every percentage).
     */
    public static TokenTheme theme(TokenTheme base, int pct) {
        float f = factor(pct);
        return new TokenTheme(base.name(), base.colors(),
                scaleTypography(base.typography(), f),
                scaleSpacing(base.spacing(), f), base.effects());
    }

    static TokenTheme.Spacing scaleSpacing(TokenTheme.Spacing s, float f) {
        return new TokenTheme.Spacing(
                scaled(s.baseGrid(), f), scaled(s.pad4(), f), scaled(s.pad8(), f),
                scaled(s.pad12(), f), scaled(s.pad16(), f),
                scaled(s.rowHeight(), f),
                // §32.13 hit-target floor: the FLOOR, not the size.
                Math.max(24, scaled(s.controlMin(), f)));
    }

    static TokenTheme.Typography scaleTypography(TokenTheme.Typography t, float f) {
        return new TokenTheme.Typography(
                scaled(t.caption(), f), scaled(t.body(), f),
                scaled(t.subhead(), f), scaled(t.title(), f));
    }

    private static int scaled(int px, float f) {
        return Math.max(1, Math.round(px * f));
    }
}
