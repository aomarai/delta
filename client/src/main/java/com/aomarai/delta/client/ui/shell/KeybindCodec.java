package com.aomarai.delta.client.ui.shell;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Remap storage (§32.11 "every binding is remappable"; §32.16
 * versioned JSON with migrations): overrides ONLY — the defaults live
 * in {@link DefaultKeybinds}, the file records just the user's changes,
 * so a schema change never strands a whole keybind set.
 *
 * <p>Same never-throws contract as {@code DockLayoutCodec}: corrupt
 * JSON, unknown version, an unknown action or a malformed entry all
 * resolve to the empty override set with the reason recorded — a bad
 * file can never brick the controls.
 */
public final class KeybindCodec {

    /** Wire version of the overrides format. */
    public static final int CURRENT_VERSION = 1;

    /** Parse outcome: the overrides plus whether it fell back, and why. */
    public record Result(Map<String, Keybind> overrides, boolean fellBack, String reason) {

        public Result {
            overrides = Map.copyOf(overrides);
        }
    }

    private KeybindCodec() {}

    /** Serialize overrides to the versioned wire form. */
    public static String serialize(Map<String, Keybind> overrides) {
        return toDocument(overrides).toString();
    }

    /**
     * The versioned wire document — public so the shell config (§32.16)
     * can embed overrides without string round trips.
     */
    public static JsonObject toDocument(Map<String, Keybind> overrides) {
        JsonObject out = new JsonObject();
        out.addProperty("version", CURRENT_VERSION);
        JsonObject binds = new JsonObject();
        for (Map.Entry<String, Keybind> e : overrides.entrySet()) {
            JsonObject b = new JsonObject();
            b.addProperty("key", e.getValue().keyCode());
            b.addProperty("modifier", e.getValue().modifier());
            binds.add(e.getKey(), b);
        }
        out.add("binds", binds);
        return out;
    }

    /** Parse; any violation yields the empty override set plus a reason. */
    public static Result parse(String json) {
        JsonElement el;
        try {
            el = JsonParser.parseString(json);
        } catch (JsonParseException e) {
            return fallback("not valid JSON: " + e.getMessage());
        }
        return fromDocument(el);
    }

    /** Parse an already-parsed wire document; never throws. */
    public static Result fromDocument(JsonElement el) {
        if (el == null || !el.isJsonObject()) {
            return fallback("root is not a JSON object");
        }
        JsonObject o = el.getAsJsonObject();
        JsonElement versionEl = o.get("version");
        if (versionEl == null || !versionEl.isJsonPrimitive()
                || !versionEl.getAsJsonPrimitive().isNumber()) {
            return fallback("missing or non-numeric version");
        }
        int version = versionEl.getAsJsonPrimitive().getAsInt();
        if (version != CURRENT_VERSION) {
            // The migration dispatch point (§32.15/§32.16 "with
            // migrations"): overrides have no earlier format yet, so
            // anything else falls back to defaults-only.
            return fallback("unsupported version " + version);
        }
        JsonElement bindsEl = o.get("binds");
        if (bindsEl == null || !bindsEl.isJsonObject()) {
            return fallback("missing binds object");
        }
        Map<String, Keybind> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : bindsEl.getAsJsonObject().entrySet()) {
            // Unknown action: the override is dead weight — reject the
            // whole document so the user learns the file is stale.
            if (!DefaultKeybinds.table().containsKey(e.getKey())) {
                return fallback("unknown action '" + e.getKey() + "'");
            }
            JsonElement be = e.getValue();
            if (be == null || !be.isJsonObject()) {
                return fallback("bind '" + e.getKey() + "' is not an object");
            }
            JsonObject bo = be.getAsJsonObject();
            JsonElement keyEl = bo.get("key");
            JsonElement modEl = bo.get("modifier");
            if (keyEl == null || !keyEl.isJsonPrimitive()
                    || !keyEl.getAsJsonPrimitive().isNumber()) {
                return fallback("bind '" + e.getKey() + "' missing key");
            }
            if (modEl == null || !modEl.isJsonPrimitive()
                    || !modEl.getAsJsonPrimitive().isString()) {
                return fallback("bind '" + e.getKey() + "' missing modifier");
            }
            try {
                out.put(e.getKey(), new Keybind(e.getKey(),
                        keyEl.getAsJsonPrimitive().getAsInt(),
                        modEl.getAsString()));
            } catch (IllegalArgumentException ex) {
                return fallback("bind '" + e.getKey() + "': " + ex.getMessage());
            }
        }
        return new Result(out, false, "");
    }

    private static Result fallback(String reason) {
        return new Result(Map.of(), true, reason);
    }
}
