package com.aomarai.delta.client.ui.tokens;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import org.junit.jupiter.api.Test;

/**
 * Schema half of the token compiler (§32.13 "acceptance criteria, not
 * suggestions"): strict fields, strict colors, origin-named E_MALFORMED
 * errors. Semantic checks live in ThemeValidationTest.
 */
class TokenThemeCodecTest {

    private static String validJson() {
        return """
        {
          "name": "test",
          "colors": {
            "surface0": "17181C", "surface1": "1F2126", "surface2": "26292F",
            "accent": "4C8DF5", "accentText": "0B0C10",
            "add": "5CB85C", "remove": "E05C5C", "change": "E0A030", "info": "58A6E0",
            "textPrimary": "EDEDEF", "textSecondary": "A8ACB4", "textDisabled": "6E737C",
            "focus": "7FB2FF", "border": "3A3E46"
          },
          "typography": { "caption": 12, "body": 14, "subhead": 16, "title": 20 },
          "spacing": { "baseGrid": 4, "pad4": 4, "pad8": 8, "pad12": 12,
                       "pad16": 16, "rowHeight": 24, "controlMin": 24 },
          "effects": { "cornerRadius": 4, "hairline": 1, "shadow": 8,
                       "motionMs": 160, "motionReduceMs": 0 }
        }
        """;
    }

    @Test
    void parsesTheFullTokenDocument() {
        TokenTheme theme = TokenThemeCodec.parse(validJson(), "test.json");
        assertEquals("test", theme.name());
        assertEquals(0xFF17181C, theme.colors().surface0());
        assertEquals(14, theme.typography().body());
        assertEquals(4, theme.spacing().baseGrid());
        assertEquals(160, theme.effects().motionMs());
    }

    @Test
    void rejectsNotJson() {
        DeltaException e = assertThrows(DeltaException.class,
                () -> TokenThemeCodec.parse("{ not json", "bad.json"));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
        assertTrue(e.getMessage().contains("bad.json"), e.getMessage());
    }

    @Test
    void rejectsMissingColorField() {
        String json = validJson().replace("\"border\": \"3A3E46\",", "").replace(
                "\"focus\": \"7FB2FF\",", "");
        DeltaException e = assertThrows(DeltaException.class,
                () -> TokenThemeCodec.parse(json, "bad.json"));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
        assertTrue(e.getMessage().contains("colors"), e.getMessage());
    }

    @Test
    void rejectsNonHexColor() {
        String json = validJson().replace("\"accent\": \"4C8DF5\"",
                "\"accent\": \"#4C8DF5\"");
        DeltaException e = assertThrows(DeltaException.class,
                () -> TokenThemeCodec.parse(json, "bad.json"));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
        assertTrue(e.getMessage().contains("6-digit hex"), e.getMessage());
    }

    @Test
    void rejectsFractionalIntegers() {
        String json = validJson().replace("\"body\": 14", "\"body\": 14.5");
        DeltaException e = assertThrows(DeltaException.class,
                () -> TokenThemeCodec.parse(json, "bad.json"));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
    }

    @Test
    void rejectsMissingSection() {
        String json = validJson().replace("\"effects\":", "\"effectz\":");
        DeltaException e = assertThrows(DeltaException.class,
                () -> TokenThemeCodec.parse(json, "bad.json"));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
        assertTrue(e.getMessage().contains("effects"), e.getMessage());
    }
}
