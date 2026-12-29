package com.aomarai.delta.client.ui.panels;

import com.aomarai.delta.client.edit.tool.ShapeTool;
import com.aomarai.delta.core.ShapeKind;
import imgui.ImGui;
import org.jspecify.annotations.NullMarked;

/**
 * Brush-style shape picker (M12, #235): all 18 {@link ShapeKind}s
 * with cutout and terrain-snap toggles, drawn through ImGui and
 * bound to the active {@link ShapeTool}.
 */
@NullMarked
public final class ShapePicker {

    private ShapePicker() {}

    public static void draw(ShapeTool tool) {
        if (!ImGui.begin("delta.ui.window.shape")) {
            ImGui.end();
            return;
        }
        int current = java.util.Arrays.asList(ShapeKind.values()).indexOf(tool.kind());
        imgui.type.ImInt index = new imgui.type.ImInt(current);
        if (ImGui.combo("Shape", index, enumNames(ShapeKind.values()))) {
            tool.setKind(ShapeKind.values()[index.get()]);
        }
        float[] radius = { (float) tool.radius() };
        if (ImGui.sliderFloat("Radius", radius, 1.0f, 32.0f)) {
            tool.setRadius(radius[0]);
        }
        boolean cutout = tool.cutout();
        if (ImGui.checkbox("Cutout", new imgui.type.ImBoolean(cutout))) {
            tool.setCutout(!cutout);
        }
        boolean snap = tool.terrainSnap();
        if (ImGui.checkbox("Terrain snap", new imgui.type.ImBoolean(snap))) {
            tool.setTerrainSnap(!snap);
        }
        ImGui.end();
    }

    private static String[] enumNames(Enum<?>[] values) {
        String[] names = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            names[i] = values[i].name();
        }
        return names;
    }
}
