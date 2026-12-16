package com.aomarai.delta.client.ui.icons;

import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Runtime half of the icon mechanism (§32.5): loads the build-time
 * baked atlas INDEX ({@code assets/delta/ui/icons/atlas-index.json},
 * produced by {@link IconAtlasBaker}) and maps {@code name × size} to
 * the icon's rect inside the atlas. The atlas texture itself is bound
 * by the game-facing layer through the raw-texture identifier
 * {@code delta:textures/ui/icons/atlas.png} — TextureManager resolves
 * the identifier path verbatim, so it must carry {@code textures/}
 * and the file extension.
 *
 * <p>Missing or malformed index → {@link DeltaException} E_MALFORMED:
 * a baked-atlas wiring failure is a build/shipping bug, not a runtime
 * condition to paper over.
 */
public final class IconAtlas {

    /** Classpath location of the baked index. */
    public static final String INDEX_RESOURCE = "/assets/delta/ui/icons/atlas-index.json";

    /** One icon's rect inside the atlas (logical pixels at baked size). */
    public record IconRect(String name, int size, int x, int y, int w, int h) {}

    /** The whole baked index. */
    public record Atlas(int width, int height, List<IconRect> icons) {
        /** Look up by name + baked size; empty when not baked. */
        public java.util.Optional<IconRect> find(String name, int size) {
            for (IconRect r : icons) {
                if (r.name().equals(name) && r.size() == size) {
                    return java.util.Optional.of(r);
                }
            }
            return java.util.Optional.empty();
        }
    }

    private IconAtlas() {}

    /** Load the baked index from the classpath. */
    public static Atlas loadBaked() {
        try (InputStream in = IconAtlas.class.getResourceAsStream(INDEX_RESOURCE)) {
            if (in == null) {
                throw new DeltaException(ErrorCode.E_INTERNAL,
                        "baked icon index missing from the classpath: "
                                + INDEX_RESOURCE
                                + " (the :client:bakeIcons Gradle task must run"
                                + " before processResources)");
            }
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new DeltaException(ErrorCode.E_INTERNAL,
                    "reading the baked icon index failed: " + e);
        }
    }

    /** Parse an index document (pure — tests feed synthetic indexes). */
    public static Atlas parse(String json) {
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (RuntimeException e) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "icon atlas index is not valid JSON: " + e.getMessage());
        }
        if (root == null || !root.isJsonObject()) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "icon atlas index: expected a JSON object");
        }
        JsonObject o = root.getAsJsonObject();
        int width = requireInt(o, "atlasWidth");
        int height = requireInt(o, "atlasHeight");
        JsonElement iconsEl = o.get("icons");
        if (iconsEl == null || !iconsEl.isJsonArray()) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "icon atlas index: missing icons array");
        }
        Map<String, IconRect> seen = new LinkedHashMap<>();
        List<IconRect> icons = new java.util.ArrayList<>();
        for (JsonElement e : iconsEl.getAsJsonArray()) {
            JsonObject io = e.isJsonObject() ? e.getAsJsonObject() : null;
            if (io == null) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "icon atlas index: icon entry is not an object");
            }
            IconRect rect = new IconRect(requireString(io, "name"),
                    requireInt(io, "size"), requireInt(io, "x"),
                    requireInt(io, "y"), requireInt(io, "w"),
                    requireInt(io, "h"));
            if (seen.put(rect.name() + "x" + rect.size(), rect) != null) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "icon atlas index: duplicate entry " + rect.name()
                                + " at size " + rect.size());
            }
            icons.add(rect);
        }
        return new Atlas(width, height, icons);
    }

    private static int requireInt(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "icon atlas index: missing numeric field '" + key + "'");
        }
        return e.getAsJsonPrimitive().getAsInt();
    }

    private static String requireString(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "icon atlas index: missing string field '" + key + "'");
        }
        return e.getAsString();
    }
}
