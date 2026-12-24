package com.aomarai.delta.client.ui.tokens;

import java.util.ArrayList;
import java.util.List;

/**
 * The §32.13 contrast acceptance criteria as executable checks: every
 * text/control pair the editor UI actually renders must meet its target
 * against the surface it sits on. This is the check the CI contrast job
 * runs (§32.19 "automated contrast and token checks on every PR") and the
 * gate a dev hot-reloaded theme must pass before it can replace the
 * current one (§32.5 "hot reload in development").
 *
 * <p>Pure: a {@link TokenTheme} in, the list of violation lines out
 * (empty = green). Each line names the pair, the measured ratio and the
 * target so failures are actionable without re-running anything.
 */
public final class ThemeValidation {

    private ThemeValidation() {}

    /** Violation lines for one theme; empty means the theme is compliant. */
    public static List<String> violations(TokenTheme theme) {
        List<String> out = new ArrayList<>();
        TokenTheme.Colors c = theme.colors();

        // Normal text on every surface elevation. #200: textSecondary
        // is body text everywhere (menus, palettes, modals) — it was
        // checked only on surface0, so a dim secondary on surface1/2
        // shipped unguarded. All three elevations now.
        check(out, theme, "textPrimary", c.textPrimary(), "surface0",
                c.surface0(), Contrast.TEXT_NORMAL);
        check(out, theme, "textPrimary", c.textPrimary(), "surface1",
                c.surface1(), Contrast.TEXT_NORMAL);
        check(out, theme, "textPrimary", c.textPrimary(), "surface2",
                c.surface2(), Contrast.TEXT_NORMAL);
        check(out, theme, "textSecondary", c.textSecondary(), "surface0",
                c.surface0(), Contrast.TEXT_NORMAL);
        check(out, theme, "textSecondary", c.textSecondary(), "surface1",
                c.surface1(), Contrast.TEXT_NORMAL);
        check(out, theme, "textSecondary", c.textSecondary(), "surface2",
                c.surface2(), Contrast.TEXT_NORMAL);

        // Meaningful components and indicators: semantic families, accent,
        // focus and disabled text all sit at the 3:1 component target.
        check(out, theme, "accent", c.accent(), "surface0", c.surface0(),
                Contrast.TEXT_LARGE_AND_COMPONENTS);
        check(out, theme, "add", c.add(), "surface0", c.surface0(),
                Contrast.TEXT_LARGE_AND_COMPONENTS);
        check(out, theme, "remove", c.remove(), "surface0", c.surface0(),
                Contrast.TEXT_LARGE_AND_COMPONENTS);
        check(out, theme, "change", c.change(), "surface0", c.surface0(),
                Contrast.TEXT_LARGE_AND_COMPONENTS);
        check(out, theme, "info", c.info(), "surface0", c.surface0(),
                Contrast.TEXT_LARGE_AND_COMPONENTS);
        check(out, theme, "focus", c.focus(), "surface0", c.surface0(),
                Contrast.FOCUS_INDICATOR);
        check(out, theme, "focus", c.focus(), "surface1", c.surface1(),
                Contrast.FOCUS_INDICATOR);
        check(out, theme, "textDisabled", c.textDisabled(), "surface0",
                c.surface0(), Contrast.TEXT_LARGE_AND_COMPONENTS);
        check(out, theme, "textDisabled", c.textDisabled(), "surface1",
                c.surface1(), Contrast.TEXT_LARGE_AND_COMPONENTS);
        check(out, theme, "textDisabled", c.textDisabled(), "surface2",
                c.surface2(), Contrast.TEXT_LARGE_AND_COMPONENTS);
        check(out, theme, "accentText", c.accentText(), "accent", c.accent(),
                Contrast.TEXT_NORMAL);

        // §32.13 hit-target floor and §32.5 grid consistency.
        TokenTheme.Spacing s = theme.spacing();
        if (s.controlMin() < 24) {
            out.add(theme.name() + ": spacing.controlMin=" + s.controlMin()
                    + " below the §32.13 hit-target floor of 24");
        }
        if (s.baseGrid() <= 0) {
            out.add(theme.name() + ": spacing.baseGrid=" + s.baseGrid()
                    + " must be positive (§32.5 4-pixel base grid)");
        } else {
            if (s.pad4() % s.baseGrid() != 0 || s.pad8() % s.baseGrid() != 0
                    || s.pad12() % s.baseGrid() != 0
                    || s.pad16() % s.baseGrid() != 0) {
                out.add(theme.name() + ": paddings are not multiples of the "
                        + "base grid (§32.5)");
            }
        }
        TokenTheme.Typography t = theme.typography();
        if (t.caption() <= 0 || t.body() <= 0 || t.subhead() <= 0
                || t.title() <= 0) {
            out.add(theme.name() + ": typography sizes must be positive");
        }
        if (t.caption() > t.body() || t.body() > t.subhead()
                || t.subhead() > t.title()) {
            out.add(theme.name() + ": typography sizes are not ordered "
                    + "caption < body < subhead < title");
        }
        return out;
    }

    private static void check(List<String> out, TokenTheme theme,
            String fgName, int fg, String bgName, int bg, double target) {
        double ratio = Contrast.contrastRatio(fg, bg);
        if (ratio < target) {
            out.add(theme.name() + ": " + fgName + " on " + bgName + " = "
                    + String.format(java.util.Locale.ROOT, "%.2f", ratio)
                    + ":1, target " + target + ":1 (§32.13)");
        }
    }
}
