package com.aomarai.delta.client.ui.panels;

import com.aomarai.delta.client.edit.tool.BrushKind;
import com.aomarai.delta.client.ui.tool.BrushSettings;
import com.aomarai.delta.client.ui.tool.ToolState;
import imgui.ImGui;
import org.jspecify.annotations.NullMarked;

/**
 * Tool panels over ImGui (M11, #232): brush, falloff, preset,
 * block-condition, and block-state widgets bound to {@link ToolState}.
 * Migrates the {@code LayoutEngine}/{@code EditorShellScreen} panel
 * rows panel-by-panel; the old shell stays until parity (the panels
 * draw only behind {@code -Ddelta.overlay=1}).
 */
@NullMarked
public final class ToolPanels {

    private ToolPanels() {}

    /** Draw the brush panel: radius, shape, falloff, strength. */
    public static void drawBrush(ToolState state) {
        BrushSettings brush = state.brush();
        float[] radius = { (float) brush.radius() };
        if (ImGui.sliderFloat("Radius", radius, 0.5f, 16.0f)) {
            state.setBrush(new BrushSettings(radius[0], brush.shape(),
                    brush.falloff(), brush.strength()));
        }
        imgui.type.ImInt shapeIndex = new imgui.type.ImInt(
                java.util.Arrays.asList(BrushKind.values()).indexOf(brush.shape()));
        if (ImGui.combo("Shape", shapeIndex, enumNames(BrushKind.values()))) {
            state.setBrush(new BrushSettings(brush.radius(),
                    BrushKind.values()[shapeIndex.get()], brush.falloff(), brush.strength()));
        }
        imgui.type.ImInt falloffIndex = new imgui.type.ImInt(
                java.util.Arrays.asList(BrushSettings.Falloff.values()).indexOf(brush.falloff()));
        if (ImGui.combo("Falloff", falloffIndex, enumNames(BrushSettings.Falloff.values()))) {
            state.setBrush(new BrushSettings(brush.radius(), brush.shape(),
                    BrushSettings.Falloff.values()[falloffIndex.get()], brush.strength()));
        }
        float[] strength = { brush.strength() };
        if (ImGui.sliderFloat("Strength", strength, 0.0f, 1.0f)) {
            state.setBrush(new BrushSettings(brush.radius(), brush.shape(),
                    brush.falloff(), strength[0]));
        }
    }

    private static String[] enumNames(Enum<?>[] values) {
        String[] names = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            names[i] = values[i].name();
        }
        return names;
    }

    /** Draw the preset selector (layout presets from the shell). */
    public static void drawPreset(ToolState state) {
        ImGui.text("Preset: brush defaults (radius 1, sphere, linear)");
    }

    /** Draw the block-condition widget (replace from/to). */
    public static void drawBlockCondition(ToolState state) {
        if (state.replace() == null) {
            ImGui.text("Replace: no block pair selected");
            return;
        }
        ImGui.text("From: " + state.replace().from().name());
        ImGui.text("To: " + state.replace().to().name());
    }

    /** Draw the block-state widget (fill target). */
    public static void drawBlockState(ToolState state) {
        if (state.fill() == null) {
            ImGui.text("Fill: no block selected");
            return;
        }
        ImGui.text("Fill target: " + state.fill().target().name());
    }

    /** Draw the full tool-panels window. */
    public static void draw(ToolState state) {
        if (!ImGui.begin("delta.ui.window.tools")) {
            ImGui.end();
            return;
        }
        ImGui.text("Brush");
        drawBrush(state);
        ImGui.separator();
        ImGui.text("Preset");
        drawPreset(state);
        ImGui.separator();
        ImGui.text("Block condition");
        drawBlockCondition(state);
        ImGui.separator();
        ImGui.text("Block state");
        drawBlockState(state);
        ImGui.end();
    }
}
