package com.aomarai.delta.client.ui.tokens;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import org.junit.jupiter.api.Test;

/**
 * Theme loading is validate-on-entry (§32.5 hot reload contract): a
 * theme that fails the schema or any §32.13 check never becomes
 * current.
 */
class ThemeStoreTest {

    @Test
    void loadsEveryBundledThemeByName() {
        for (String name : ThemeStore.BUNDLED_THEMES) {
            TokenTheme theme = ThemeStore.loadBundled(name);
            assertEquals(name, theme.name());
            assertTrue(ThemeValidation.violations(theme).isEmpty());
        }
    }

    @Test
    void missingBundledThemeIsATypedError() {
        DeltaException e = assertThrows(DeltaException.class,
                () -> ThemeStore.loadBundled("no-such-theme"));
        assertEquals(ErrorCode.E_INTERNAL, e.code());
        assertTrue(e.getMessage().contains("no-such-theme"), e.getMessage());
    }

    @Test
    void parseThemeRejectsSchemaViolations() {
        DeltaException e = assertThrows(DeltaException.class,
                () -> ThemeStore.parseTheme("{\"name\": \"x\"}", "x.json"));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
    }

    @Test
    void parseThemeRejectsInaccessibleThemes() {
        // Schema-valid dark palette with the accent flattened onto the
        // surface: validation must catch it before it can go current.
        String json = """
        {
          "name": "broken",
          "colors": {
            "surface0": "FFFFFF", "surface1": "FFFFFF", "surface2": "FFFFFF",
            "accent": "FFFFFF", "accentText": "000000",
            "add": "FFFFFF", "remove": "FFFFFF", "change": "FFFFFF", "info": "FFFFFF",
            "textPrimary": "000000", "textSecondary": "000000",
            "textDisabled": "000000", "focus": "FFFFFF", "border": "EEEEEE"
          },
          "typography": { "caption": 12, "body": 14, "subhead": 16, "title": 20 },
          "spacing": { "baseGrid": 4, "pad4": 4, "pad8": 8, "pad12": 12,
                       "pad16": 16, "rowHeight": 24, "controlMin": 24 },
          "effects": { "cornerRadius": 4, "hairline": 1, "shadow": 8,
                       "motionMs": 160, "motionReduceMs": 0 }
        }
        """;
        DeltaException e = assertThrows(DeltaException.class,
                () -> ThemeStore.parseTheme(json, "broken.json"));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
        assertTrue(e.getMessage().contains("§32.13"), e.getMessage());
    }

    @Test
    void devSwapReplacesCurrentAndRestores() {
        TokenTheme original = ThemeStore.current();
        try {
            TokenTheme light = ThemeStore.loadBundled("light");
            ThemeStore.useDevTheme(light);
            assertEquals("light", ThemeStore.current().name());
        } finally {
            ThemeStore.useDevTheme(original);
            assertEquals(original.name(), ThemeStore.current().name());
        }
    }
}
