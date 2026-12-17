package com.aomarai.delta.client.ui.shell;

import com.aomarai.delta.client.ui.dock.DockLayoutCodec;
import com.aomarai.delta.client.ui.dock.DockNode;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The shell config wire format (§32.16 "stored as versioned JSON ...
 * with migrations" + §32.15 "always fall back to defaults on a bad
 * file — never crash the editor"):
 *
 * <pre>
 * {"version":1,
 *  "theme":"dark",
 *  "settings":{"reduceMotion":false,"textScalePct":100,"railExpanded":true,
 *              "hintPinned":false,"hudVisible":true},
 *  "preset":"build",
 *  "dock":&lt;DockLayoutCodec document, or null for an empty dock&gt;,
 *  "floaters":[{"x":0,"y":0,"w":240,"h":180,"collapsed":false,
 *               "content":&lt;DockLayoutCodec tree node&gt;}, ...],
 *  "keybinds":{"ui.undo":{"key":90,"modifier":"CONTROL_OR_COMMAND"}, ...},
 *  "onboarding":{"overlayDone":false,"tipDismissed":false,"seenHints":[]}}
 * </pre>
 *
 * The dock arrangement and keybind overrides embed the two UI0 codecs'
 * document forms — one tree dialect, one modifier vocabulary, no
 * duplication. Version != 1 is the migration dispatch point (§32.16):
 * overrides and floaters have no earlier format yet, so any other
 * version falls back. Parse NEVER throws: JSON errors, type errors,
 * validation errors and unknown actions all resolve to
 * {@link ShellConfig#defaults()} with the reason recorded, the same
 * philosophy as {@code DockLayoutCodec.parse}. The onboarding state
 * (#166) is an additive lenient field like the settings flags — a
 * pre-#166 version-1 document reads it as {@code fresh()}.
 */
public final class ShellConfigCodec {

    /** Wire version of the shell config format. */
    public static final int CURRENT_VERSION = 1;

    /** Parse outcome: the config plus fallback status and reason. */
    public record Result(ShellConfig config, boolean fellBackToDefault, String reason) {}

    private ShellConfigCodec() {}

    /** Serialize to the versioned wire form. */
    public static String serialize(ShellConfig c) {
        return toDocument(c).toString();
    }

    /** The versioned wire document itself. */
    public static JsonObject toDocument(ShellConfig c) {
        JsonObject out = new JsonObject();
        out.addProperty("version", CURRENT_VERSION);
        out.addProperty("theme", c.theme());
        JsonObject settings = new JsonObject();
        settings.addProperty("reduceMotion", c.reduceMotion());
        settings.addProperty("textScalePct", c.textScalePct());
        settings.addProperty("railExpanded", c.railExpanded());
        settings.addProperty("hintPinned", c.hintPinned());
        settings.addProperty("hudVisible", c.hudVisible());
        settings.addProperty("mouseSwapButtons", c.mouseSwapButtons());
        settings.addProperty("quickMenuMode", c.quickMenuMode());
        settings.addProperty("builderAutoCreative", c.builderAutoCreative());
        settings.addProperty("helpMode", c.helpMode());
        out.add("settings", settings);
        out.addProperty("preset", c.preset());
        out.add("dock", c.dockRoot() == null
                ? JsonNull.INSTANCE
                : DockLayoutCodec.toDocument(c.dockRoot()));
        JsonArray floaters = new JsonArray();
        for (FloatingWindow f : c.floaters()) {
            JsonObject fo = new JsonObject();
            fo.addProperty("x", f.x());
            fo.addProperty("y", f.y());
            fo.addProperty("w", f.w());
            fo.addProperty("h", f.h());
            fo.addProperty("collapsed", f.collapsed());
            fo.add("content", DockLayoutCodec.treeToJson(f.content()));
            floaters.add(fo);
        }
        out.add("floaters", floaters);
        out.add("keybinds", KeybindCodec.toDocument(c.keybindOverrides()));
        JsonObject onboarding = new JsonObject();
        onboarding.addProperty("overlayDone", c.onboarding().overlayDone());
        onboarding.addProperty("tipDismissed", c.onboarding().tipDismissed());
        JsonArray seenHints = new JsonArray();
        for (String id : c.onboarding().seenHintsSorted()) {
            seenHints.add(id);
        }
        onboarding.add("seenHints", seenHints);
        out.add("onboarding", onboarding);
        return out;
    }

    /** Parse; any violation yields the default config plus a reason. */
    public static Result parse(String json) {
        JsonElement el;
        try {
            el = JsonParser.parseString(json);
        } catch (JsonParseException e) {
            return fallback("not valid JSON: " + e.getMessage());
        }
        return fromDocument(el);
    }

    /** Parse an already-parsed document; never throws. */
    public static Result fromDocument(JsonElement el) {
        if (el == null || !el.isJsonObject()) {
            return fallback("root is not a JSON object");
        }
        JsonObject o = el.getAsJsonObject();
        JsonElement versionEl = o.get("version");
        if (!isInt(versionEl)) {
            return fallback("missing or non-numeric version");
        }
        int version = versionEl.getAsJsonPrimitive().getAsInt();
        if (version != CURRENT_VERSION) {
            // The migration dispatch point (§32.16): no earlier shell
            // config format exists yet, so anything else falls back.
            return fallback("unsupported version " + version);
        }
        try {
            String theme = requireString(o, "theme");
            JsonObject settings = requireObject(o, "settings");
            boolean reduceMotion = requireBool(settings, "reduceMotion");
            int textScalePct = requireInt(settings, "textScalePct");
            boolean railExpanded = requireBool(settings, "railExpanded");
            boolean hintPinned = requireBool(settings, "hintPinned");
            boolean hudVisible = requireBool(settings, "hudVisible");
            // Additive fields (#162 swap, #164 quick menu mode, #165
            // builder auto-creative, #167 help mode): parsed LENIENTLY
            // so a v1 document written before the setting existed still
            // loads — this is
            // the additive-compat path ahead of any version bump. An
            // unknown mode VALUE is not lenient: the record's validation
            // rejects it into the fallback path, like an unknown preset.
            boolean mouseSwapButtons = optBool(settings, "mouseSwapButtons");
            String quickMenuMode = optString(settings, "quickMenuMode",
                    ShellConfig.QM_MODE_HOLD);
            boolean builderAutoCreative = optBool(settings, "builderAutoCreative");
            boolean helpMode = optBool(settings, "helpMode");
            String preset = requireString(o, "preset");
            if (LayoutPresets.Preset.fromWire(preset) == null) {
                return fallback("unknown preset '" + preset + "'");
            }
            JsonElement dockEl = o.get("dock");
            DockNode dockRoot = null;
            if (dockEl != null && !dockEl.isJsonNull()) {
                DockLayoutCodec.DockLayout dock = DockLayoutCodec.fromDocument(dockEl);
                if (dock.fellBackToDefault()) {
                    return fallback("dock: " + dock.reason());
                }
                dockRoot = dock.root();
            }
            List<FloatingWindow> floaters = new ArrayList<>();
            JsonElement floatersEl = o.get("floaters");
            if (floatersEl != null && floatersEl.isJsonArray()) {
                for (JsonElement fe : floatersEl.getAsJsonArray()) {
                    if (fe == null || !fe.isJsonObject()) {
                        return fallback("floater is not an object");
                    }
                    JsonObject fo = fe.getAsJsonObject();
                    DockNode content = DockLayoutCodec.treeFromJson(
                            require(fo, "content"));
                    floaters.add(new FloatingWindow(
                            requireInt(fo, "x"), requireInt(fo, "y"),
                            requireInt(fo, "w"), requireInt(fo, "h"),
                            requireBool(fo, "collapsed"), content));
                }
            }
            KeybindCodec.Result binds = KeybindCodec.fromDocument(o.get("keybinds"));
            if (binds.fellBack()) {
                return fallback("keybinds: " + binds.reason());
            }
            // Onboarding (#166): additive and lenient — absent OR
            // wrong-typed reads as fresh (the pre-#166 document path,
            // the same compatibility path as the settings flags). A
            // seenHints entry that is not a string is skipped, never
            // fatal; duplicates collapse in the record's Set.
            OnboardingState onboarding = OnboardingState.fresh();
            JsonElement obEl = o.get("onboarding");
            if (obEl != null && obEl.isJsonObject()) {
                JsonObject ob = obEl.getAsJsonObject();
                Set<String> seen = new HashSet<>();
                JsonElement hintsEl = ob.get("seenHints");
                if (hintsEl != null && hintsEl.isJsonArray()) {
                    for (JsonElement he : hintsEl.getAsJsonArray()) {
                        if (he != null && he.isJsonPrimitive()
                                && he.getAsJsonPrimitive().isString()) {
                            seen.add(he.getAsString());
                        }
                    }
                }
                onboarding = new OnboardingState(
                        optBool(ob, "overlayDone"), optBool(ob, "tipDismissed"),
                        seen);
            }
            ShellConfig config = new ShellConfig(theme, reduceMotion, textScalePct,
                    railExpanded, hintPinned, hudVisible, mouseSwapButtons,
                    quickMenuMode, builderAutoCreative, preset, dockRoot,
                    floaters, binds.overrides(), onboarding, helpMode);
            return new Result(config, false, "");
        } catch (IllegalArgumentException | IllegalStateException e) {
            return fallback(e.getMessage());
        }
    }

    private static boolean isInt(JsonElement el) {
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber();
    }

    private static JsonElement require(JsonObject o, String field) {
        JsonElement el = o.get(field);
        if (el == null) {
            throw new IllegalArgumentException("missing '" + field + "'");
        }
        return el;
    }

    private static JsonObject requireObject(JsonObject o, String field) {
        JsonElement el = require(o, field);
        if (!el.isJsonObject()) {
            throw new IllegalArgumentException("'" + field + "' is not an object");
        }
        return el.getAsJsonObject();
    }

    private static String requireString(JsonObject o, String field) {
        JsonElement el = require(o, field);
        if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("'" + field + "' is not a string");
        }
        return el.getAsString();
    }

    private static boolean requireBool(JsonObject o, String field) {
        JsonElement el = require(o, field);
        if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("'" + field + "' is not a boolean");
        }
        return el.getAsBoolean();
    }

    /** An optional boolean: absent OR wrong-typed both default (additive fields). */
    private static boolean optBool(JsonObject o, String field) {
        JsonElement el = o.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isBoolean()) {
            return false;
        }
        return el.getAsBoolean();
    }

    /** An optional string: absent OR wrong-typed both default (additive fields). */
    private static String optString(JsonObject o, String field, String fallback) {
        JsonElement el = o.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            return fallback;
        }
        return el.getAsString();
    }

    private static int requireInt(JsonObject o, String field) {
        JsonElement el = require(o, field);
        if (!isInt(el)) {
            throw new IllegalArgumentException("'" + field + "' is not a number");
        }
        return el.getAsJsonPrimitive().getAsInt();
    }

    private static Result fallback(String reason) {
        return new Result(ShellConfig.defaults(), true, reason);
    }
}
