package com.aomarai.delta.client.ui.imgui;

import org.jspecify.annotations.NullMarked;

/**
 * One ImGui vertex: screen-space position, texture UV, ARGB color
 * (M11, #228). Pure — the draw-data batcher is unit-testable headless.
 */
@NullMarked
public record ImguiVertex(float x, float y, float u, float v, int colorArgb) {}
