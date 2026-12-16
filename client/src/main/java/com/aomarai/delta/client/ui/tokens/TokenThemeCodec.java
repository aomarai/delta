package com.aomarai.delta.client.ui.tokens;

import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * The token data file → theme object compiler (§32.15 "design tokens in a
 * data file compiled into a theme object"; §32.5 token groups).
 *
 * <p>Strict by construction (§32.13 acceptance criteria, not
 * suggestions): every field is required, colors are 6-digit hex strings
 * (opaque only), and any malformed input throws {@link ErrorCode#E_MALFORMED}
 * naming the origin file and the exact JSON path. Semantic checks
 * (contrast targets, hit-target floor, grid consistency) live in
 * {@link ThemeValidation} — this class owns schema only.
 */
public final class TokenThemeCodec {

    private TokenThemeCodec() {}

    /** Parse one theme document. {@code origin} names the file for errors. */
    public static TokenTheme parse(String json, String origin) {
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (JsonParseException e) {
            throw malformed(origin, "(root)", "not valid JSON: " + e.getMessage());
        }
        JsonObject obj = requireObject(root, origin, "(root)");
        String name = requireString(obj, "name", origin, "(root)");
        TokenTheme.Colors colors = parseColors(
                requireObject(obj.get("colors"), origin, "(root).colors"),
                origin, "(root).colors");
        TokenTheme.Typography typography = parseTypography(
                requireObject(obj.get("typography"), origin, "(root).typography"),
                origin, "(root).typography");
        TokenTheme.Spacing spacing = parseSpacing(
                requireObject(obj.get("spacing"), origin, "(root).spacing"),
                origin, "(root).spacing");
        TokenTheme.Effects effects = parseEffects(
                requireObject(obj.get("effects"), origin, "(root).effects"),
                origin, "(root).effects");
        return new TokenTheme(name, colors, typography, spacing, effects);
    }

    private static TokenTheme.Colors parseColors(JsonObject o, String origin, String path) {
        return new TokenTheme.Colors(
                requireColor(o, "surface0", origin, path),
                requireColor(o, "surface1", origin, path),
                requireColor(o, "surface2", origin, path),
                requireColor(o, "accent", origin, path),
                requireColor(o, "accentText", origin, path),
                requireColor(o, "add", origin, path),
                requireColor(o, "remove", origin, path),
                requireColor(o, "change", origin, path),
                requireColor(o, "info", origin, path),
                requireColor(o, "textPrimary", origin, path),
                requireColor(o, "textSecondary", origin, path),
                requireColor(o, "textDisabled", origin, path),
                requireColor(o, "focus", origin, path),
                requireColor(o, "border", origin, path));
    }

    private static TokenTheme.Typography parseTypography(JsonObject o, String origin, String path) {
        return new TokenTheme.Typography(
                requireInt(o, "caption", origin, path),
                requireInt(o, "body", origin, path),
                requireInt(o, "subhead", origin, path),
                requireInt(o, "title", origin, path));
    }

    private static TokenTheme.Spacing parseSpacing(JsonObject o, String origin, String path) {
        return new TokenTheme.Spacing(
                requireInt(o, "baseGrid", origin, path),
                requireInt(o, "pad4", origin, path),
                requireInt(o, "pad8", origin, path),
                requireInt(o, "pad12", origin, path),
                requireInt(o, "pad16", origin, path),
                requireInt(o, "rowHeight", origin, path),
                requireInt(o, "controlMin", origin, path));
    }

    private static TokenTheme.Effects parseEffects(JsonObject o, String origin, String path) {
        return new TokenTheme.Effects(
                requireInt(o, "cornerRadius", origin, path),
                requireInt(o, "hairline", origin, path),
                requireInt(o, "shadow", origin, path),
                requireInt(o, "motionMs", origin, path),
                requireInt(o, "motionReduceMs", origin, path));
    }

    private static JsonObject requireObject(JsonElement e, String origin, String path) {
        if (e == null || !e.isJsonObject()) {
            throw malformed(origin, path, "expected a JSON object");
        }
        return e.getAsJsonObject();
    }

    private static String requireString(JsonObject o, String key, String origin, String path) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) {
            throw malformed(origin, path + "." + key, "expected a string");
        }
        return e.getAsString();
    }

    private static int requireInt(JsonObject o, String key, String origin, String path) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) {
            throw malformed(origin, path + "." + key, "expected an integer");
        }
        double d = e.getAsDouble();
        if (d != Math.rint(d)) {
            throw malformed(origin, path + "." + key, "expected an integer, got " + d);
        }
        return (int) d;
    }

    /** 6-digit hex (opaque only); alpha-bearing forms are rejected. */
    private static int requireColor(JsonObject o, String key, String origin, String path) {
        String hex = requireString(o, key, origin, path);
        if (hex.length() != 6 || !hex.matches("[0-9A-Fa-f]{6}")) {
            throw malformed(origin, path + "." + key,
                    "expected a 6-digit hex color (opaque only), got '" + hex + "'");
        }
        return 0xFF000000 | Integer.parseInt(hex, 16);
    }

    private static DeltaException malformed(String origin, String path, String what) {
        return new DeltaException(ErrorCode.E_MALFORMED,
                "theme '" + origin + "' at " + path + ": " + what);
    }
}
