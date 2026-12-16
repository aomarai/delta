package com.aomarai.delta.client.ui.dock;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Versioned-JSON serialization for the dock tree (§32.15 "serialized to
 * versioned JSON with migrations and a validated fallback to the default
 * layout if a file is corrupt").
 *
 * <p>Two halves: {@link #serialize} writes the current version;
 * {@link #parse} NEVER throws — schema violations, unsupported versions
 * (the migration dispatch point) and pathological nesting all resolve to
 * {@link #defaultLayout()} with the reason recorded, so a corrupt user
 * file can never brick the editor's layout.
 */
public final class DockLayoutCodec {

    /** Wire version of the tree format below. */
    public static final int CURRENT_VERSION = 1;

    /** Nesting guard: deeper trees are corrupt by definition. */
    private static final int MAX_DEPTH = 32;

    /** Parse outcome: the tree plus whether it fell back, and why. */
    public record DockLayout(DockNode root, boolean fellBackToDefault, String reason) {}

    private DockLayoutCodec() {}

    /** The spike's default editor arrangement (also the fallback). */
    public static DockNode defaultLayout() {
        return new DockNode.Split(DockNode.Split.Orientation.HORIZONTAL, 0.72,
                new DockNode.Split(DockNode.Split.Orientation.VERTICAL, 0.5,
                        new DockNode.Panel("selection"),
                        new DockNode.Panel("fill")),
                new DockNode.TabGroup(java.util.List.of("replace", "history"), 0));
    }

    /** Serialize a tree to the versioned wire form. */
    public static String serialize(DockNode root) {
        return toDocument(root).toString();
    }

    /**
     * The versioned wire document itself — public so the UI1 shell config
     * (§32.16) can embed the dock arrangement without string round trips.
     */
    public static JsonObject toDocument(DockNode root) {
        JsonObject out = new JsonObject();
        out.addProperty("version", CURRENT_VERSION);
        out.add("root", treeToJson(root));
        return out;
    }

    /** Parse; corrupt or unknown-version input yields the default layout. */
    public static DockLayout parse(String json) {
        JsonElement rootEl;
        try {
            rootEl = JsonParser.parseString(json);
        } catch (JsonParseException e) {
            return fallback("not valid JSON: " + e.getMessage());
        }
        return fromDocument(rootEl);
    }

    /** Parse an already-parsed wire document; never throws (§32.15). */
    public static DockLayout fromDocument(JsonElement rootEl) {
        if (rootEl == null || !rootEl.isJsonObject()) {
            return fallback("root is not a JSON object");
        }
        JsonObject rootObj = rootEl.getAsJsonObject();
        JsonElement versionEl = rootObj.get("version");
        if (versionEl == null || !versionEl.isJsonPrimitive()
                || !versionEl.getAsJsonPrimitive().isNumber()) {
            return fallback("missing or non-numeric version");
        }
        int version = versionEl.getAsJsonPrimitive().getAsInt();
        if (version != CURRENT_VERSION) {
            // The migration dispatch point (§32.15 "with migrations"):
            // no migrated format exists yet, so anything else falls back.
            return fallback("unsupported version " + version);
        }
        JsonElement rootTree = rootObj.get("root");
        if (rootTree == null) {
            return fallback("missing root");
        }
        try {
            return new DockLayout(treeFromJson(rootTree, 0), false, "");
        } catch (RuntimeException e) {
            return fallback(e.getMessage());
        }
    }

    private static DockLayout fallback(String reason) {
        return new DockLayout(defaultLayout(), true, reason);
    }

    /** One tree node as its wire object (public for embedding in shells). */
    public static JsonObject treeToJson(DockNode node) {
        JsonObject o = new JsonObject();
        switch (node) {
            case DockNode.Panel p -> {
                o.addProperty("type", "panel");
                o.addProperty("id", p.id());
            }
            case DockNode.Split s -> {
                o.addProperty("type", "split");
                o.addProperty("orientation", s.orientation().name()
                        .toLowerCase(java.util.Locale.ROOT));
                o.addProperty("ratio", s.ratio());
                o.add("first", treeToJson(s.first()));
                o.add("second", treeToJson(s.second()));
            }
            case DockNode.TabGroup t -> {
                o.addProperty("type", "tabs");
                JsonArray panels = new JsonArray();
                for (String id : t.panelIds()) {
                    panels.add(id);
                }
                o.add("panels", panels);
                o.addProperty("active", t.activeIndex());
            }
        }
        return o;
    }

    /**
     * Parse one tree node (public for embedding); throws IllegalArgumentException
     * on any violation — callers wrap it in their own fallback semantics.
     */
    public static DockNode treeFromJson(JsonElement e) {
        return treeFromJson(e, 0);
    }

    private static DockNode treeFromJson(JsonElement e, int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("tree nests deeper than " + MAX_DEPTH);
        }
        if (e == null || !e.isJsonObject()) {
            throw new IllegalArgumentException("node at depth " + depth
                    + " is not a JSON object");
        }
        JsonObject o = e.getAsJsonObject();
        JsonElement typeEl = o.get("type");
        if (typeEl == null || !typeEl.isJsonPrimitive()
                || !typeEl.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("node missing type");
        }
        String type = typeEl.getAsString();
        switch (type) {
            case "panel" -> {
                return new DockNode.Panel(requireString(o, "id", depth));
            }
            case "split" -> {
                JsonElement orientationEl = o.get("orientation");
                if (orientationEl == null || !orientationEl.isJsonPrimitive()) {
                    throw new IllegalArgumentException("split missing orientation");
                }
                DockNode.Split.Orientation orientation;
                try {
                    orientation = DockNode.Split.Orientation
                            .valueOf(orientationEl.getAsString()
                                    .toUpperCase(java.util.Locale.ROOT));
                } catch (IllegalArgumentException ex) {
                    throw new IllegalArgumentException(
                            "split orientation '" + orientationEl.getAsString() + "'");
                }
                JsonElement ratioEl = o.get("ratio");
                if (ratioEl == null || !ratioEl.isJsonPrimitive()
                        || !ratioEl.getAsJsonPrimitive().isNumber()) {
                    throw new IllegalArgumentException("split missing ratio");
                }
                double ratio = ratioEl.getAsJsonPrimitive().getAsDouble();
                DockNode first = treeFromJson(o.get("first"), depth + 1);
                DockNode second = treeFromJson(o.get("second"), depth + 1);
                return new DockNode.Split(orientation, ratio, first, second);
            }
            case "tabs" -> {
                JsonElement panelsEl = o.get("panels");
                if (panelsEl == null || !panelsEl.isJsonArray()) {
                    throw new IllegalArgumentException("tabs missing panels array");
                }
                JsonArray arr = panelsEl.getAsJsonArray();
                if (arr.isEmpty()) {
                    throw new IllegalArgumentException("tabs panels array is empty");
                }
                java.util.List<String> ids = new java.util.ArrayList<>(arr.size());
                for (JsonElement el : arr) {
                    if (el == null || !el.isJsonPrimitive()
                            || !el.getAsJsonPrimitive().isString()) {
                        throw new IllegalArgumentException("tabs panel id not a string");
                    }
                    ids.add(el.getAsString());
                }
                JsonElement activeEl = o.get("active");
                if (activeEl == null || !activeEl.isJsonPrimitive()
                        || !activeEl.getAsJsonPrimitive().isNumber()) {
                    throw new IllegalArgumentException("tabs missing active index");
                }
                return new DockNode.TabGroup(ids,
                        activeEl.getAsJsonPrimitive().getAsInt());
            }
            default -> throw new IllegalArgumentException("unknown node type '" + type + "'");
        }
    }

    private static String requireString(JsonObject o, String key, int depth) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("missing string field '" + key
                    + "' at depth " + depth);
        }
        String s = e.getAsString();
        if (s.isEmpty()) {
            throw new IllegalArgumentException("empty string field '" + key + "'");
        }
        return s;
    }
}
