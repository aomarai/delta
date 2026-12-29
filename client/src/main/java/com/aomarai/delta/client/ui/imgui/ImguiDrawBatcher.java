package com.aomarai.delta.client.ui.imgui;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * Translates ImGui draw-data buffers into triangles (M11, #228).
 * ImGui vertex layout: {@code x, y, u, v} floats followed by an
 * ARGB color int, stride 20 bytes; indices are 16-bit. Pure: the
 * backend extracts the native buffers and hands them here.
 */
@NullMarked
public final class ImguiDrawBatcher {

    /** Bytes per ImGui vertex (x, y, u, v floats + color int). */
    public static final int VERTEX_STRIDE = 20;

    private ImguiDrawBatcher() {}

    /**
     * Batch one draw command: {@code idxCount} indices starting at
     * {@code idxOffset}, vertices starting at {@code vtxOffset}.
     * Incomplete triangles (fewer than 3 indices) are dropped.
     */
    public static List<ImguiTriangle> batch(float[] positionsAndUvs,
            int[] colors, short[] indices, int vtxOffset, int idxOffset,
            int idxCount) {
        List<ImguiTriangle> triangles = new ArrayList<>();
        for (int i = 0; i + 2 < idxCount; i += 3) {
            ImguiVertex a = vertexAt(positionsAndUvs, colors, vtxOffset + indices[idxOffset + i]);
            ImguiVertex b = vertexAt(positionsAndUvs, colors, vtxOffset + indices[idxOffset + i + 1]);
            ImguiVertex c = vertexAt(positionsAndUvs, colors, vtxOffset + indices[idxOffset + i + 2]);
            triangles.add(new ImguiTriangle(a, b, c));
        }
        return triangles;
    }

    private static ImguiVertex vertexAt(float[] positionsAndUvs, int[] colors, int vertex) {
        int base = vertex * 4;
        return new ImguiVertex(positionsAndUvs[base], positionsAndUvs[base + 1],
                positionsAndUvs[base + 2], positionsAndUvs[base + 3], colors[vertex]);
    }
}
