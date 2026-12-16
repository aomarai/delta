package com.aomarai.delta.client.ui.icons;

import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;

/**
 * Strict parser for icon source documents (§32.5 vector sources). The
 * build-time baker and its tests share this entry point; malformed
 * input throws {@link ErrorCode#E_MALFORMED} naming the origin file.
 */
public final class IconSourceCodec {

    private IconSourceCodec() {}

    /** Parse one icon source document. */
    public static IconSource parse(String json, String origin) {
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (JsonParseException e) {
            throw malformed(origin, "(root)", "not valid JSON: " + e.getMessage());
        }
        if (root == null || !root.isJsonObject()) {
            throw malformed(origin, "(root)", "expected a JSON object");
        }
        JsonObject o = root.getAsJsonObject();
        JsonElement nameEl = o.get("name");
        if (nameEl == null || !nameEl.isJsonPrimitive()
                || !nameEl.getAsJsonPrimitive().isString()) {
            throw malformed(origin, "name", "expected a string");
        }
        JsonElement gridEl = o.get("grid");
        if (gridEl == null || !gridEl.isJsonPrimitive()
                || !gridEl.getAsJsonPrimitive().isNumber()) {
            throw malformed(origin, "grid", "expected an integer");
        }
        int grid = gridEl.getAsJsonPrimitive().getAsInt();
        JsonElement strokesEl = o.get("strokes");
        if (strokesEl == null || !strokesEl.isJsonArray()) {
            throw malformed(origin, "strokes", "expected an array");
        }
        List<int[]> strokes = new ArrayList<>();
        JsonArray arr = strokesEl.getAsJsonArray();
        for (int i = 0; i < arr.size(); i++) {
            JsonElement s = arr.get(i);
            if (s == null || !s.isJsonArray()) {
                throw malformed(origin, "strokes[" + i + "]", "expected an array");
            }
            JsonArray pts = s.getAsJsonArray();
            int[] flat = new int[pts.size()];
            for (int j = 0; j < pts.size(); j++) {
                JsonElement v = pts.get(j);
                if (v == null || !v.isJsonPrimitive()
                        || !v.getAsJsonPrimitive().isNumber()) {
                    throw malformed(origin, "strokes[" + i + "][" + j + "]",
                            "expected a number");
                }
                flat[j] = v.getAsJsonPrimitive().getAsInt();
            }
            strokes.add(flat);
        }
        try {
            return new IconSource(nameEl.getAsString(), grid, strokes);
        } catch (IllegalArgumentException e) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "icon source '" + origin + "': " + e.getMessage());
        }
    }

    private static DeltaException malformed(String origin, String path, String what) {
        return new DeltaException(ErrorCode.E_MALFORMED,
                "icon source '" + origin + "' at " + path + ": " + what);
    }
}
