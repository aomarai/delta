package com.aomarai.delta.client.ui.imgui;

import org.jspecify.annotations.NullMarked;

/** One ImGui triangle over {@link ImguiVertex}. */
@NullMarked
public record ImguiTriangle(ImguiVertex a, ImguiVertex b, ImguiVertex c) {}
