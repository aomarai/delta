package com.aomarai.delta.client.ui.tokens;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * §32.13 as executable acceptance criteria — THE CI CONTRAST CHECK:
 * every bundled theme must be green, and deliberately broken themes
 * must be caught with actionable violation lines. This test is what the
 * {@code ui-token-contrast} PR job runs.
 */
class ThemeValidationTest {

    @Test
    void everyBundledThemeIsGreen() {
        for (String name : ThemeStore.BUNDLED_THEMES) {
            TokenTheme theme = ThemeStore.loadBundled(name);
            List<String> violations = ThemeValidation.violations(theme);
            assertTrue(violations.isEmpty(),
                    "theme '" + name + "' must be §32.13-green, got: " + violations);
        }
    }

    @Test
    void bundledThemeNamesMatchTheDeclaredSet() {
        assertEquals(List.of("dark", "light", "high-contrast"),
                ThemeStore.BUNDLED_THEMES);
        assertEquals("dark", ThemeStore.DEFAULT_THEME);
    }

    @Test
    void invisibleAccentIsCaught() {
        TokenTheme dark = ThemeStore.loadBundled("dark");
        TokenTheme broken = withAccentEqualSurface0(dark);
        List<String> violations = ThemeValidation.violations(broken);
        assertTrue(violations.stream().anyMatch(v -> v.contains("accent")),
                violations.toString());
    }

    @Test
    void smallHitTargetIsCaught() {
        TokenTheme dark = ThemeStore.loadBundled("dark");
        TokenTheme broken = new TokenTheme(dark.name(), dark.colors(),
                dark.typography(),
                new TokenTheme.Spacing(dark.spacing().baseGrid(),
                        dark.spacing().pad4(), dark.spacing().pad8(),
                        dark.spacing().pad12(), dark.spacing().pad16(),
                        dark.spacing().rowHeight(), 8),
                dark.effects());
        List<String> violations = ThemeValidation.violations(broken);
        assertTrue(violations.stream().anyMatch(v -> v.contains("controlMin")),
                violations.toString());
    }

    @Test
    void unorderedTypographyIsCaught() {
        TokenTheme dark = ThemeStore.loadBundled("dark");
        TokenTheme broken = new TokenTheme(dark.name(), dark.colors(),
                new TokenTheme.Typography(20, 14, 16, 12),
                dark.spacing(), dark.effects());
        List<String> violations = ThemeValidation.violations(broken);
        assertTrue(violations.stream().anyMatch(v -> v.contains("typography")),
                violations.toString());
    }

    /** Rebuild the dark theme with accent = surface0 (contrast 1:1). */
    private static TokenTheme withAccentEqualSurface0(TokenTheme dark) {
        TokenTheme.Colors c = dark.colors();
        TokenTheme.Colors broken = new TokenTheme.Colors(c.surface0(), c.surface1(),
                c.surface2(), c.surface0(), c.accentText(), c.add(), c.remove(),
                c.change(), c.info(), c.textPrimary(), c.textSecondary(),
                c.textDisabled(), c.focus(), c.border());
        return new TokenTheme(dark.name(), broken, dark.typography(),
                dark.spacing(), dark.effects());
    }
}
