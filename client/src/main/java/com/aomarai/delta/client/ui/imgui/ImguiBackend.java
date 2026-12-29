package com.aomarai.delta.client.ui.imgui;

import imgui.ImDrawData;
import imgui.ImFontAtlas;
import imgui.ImFontConfig;
import imgui.ImGui;
import imgui.ImVec2;
import imgui.glfw.ImGuiImplGlfw;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * The Dear ImGui backend (M11, #228): vanilla GLFW input through
 * {@link ImGuiImplGlfw} (no SDL), a font atlas with glyph ranges,
 * and draw-data extraction into {@link ImguiTriangle} batches for
 * the vanilla-pass renderer. Rendering itself lives in
 * {@link ImguiRenderer}; this class owns the frame lifecycle and
 * the {@link ImguiFrameBudget} measurement.
 */
@NullMarked
public final class ImguiBackend {

    private final ImGuiImplGlfw glfw = new ImGuiImplGlfw();
    private final ImguiFrameBudget budget = new ImguiFrameBudget();
    private ImFontAtlas fontAtlas;
    private boolean initialized = false;

    /** Create the context and bind the vanilla GLFW window. */
    public void init(long glfwHandle) {
        ImFontAtlas atlas = new ImFontAtlas();
        ImFontConfig config = new ImFontConfig();
        config.setSizePixels(18.0f);
        // Default range plus the Latin-1 supplement (0x80–0xFF).
        short[] ranges = new short[4];
        ranges[0] = 0x20;
        ranges[1] = 0x7E;
        ranges[2] = 0x80;
        ranges[3] = 0xFF;
        config.setGlyphRanges(ranges);
        atlas.addFontDefault(config);
        // The binding builds the atlas lazily on first use.
        ImGui.createContext(atlas);
        glfw.init(glfwHandle, true);
        fontAtlas = atlas;
        initialized = true;
    }

    /** The built font atlas (for the renderer upload). */
    public ImFontAtlas fontAtlas() {
        return fontAtlas;
    }

    public boolean initialized() {
        return initialized;
    }

    public ImguiFrameBudget budget() {
        return budget;
    }

    /** Begin a frame (input + ImGui state). */
    public void newFrame() {
        if (!initialized) {
            return;
        }
        budget.measure(() -> {
            glfw.newFrame();
            ImGui.newFrame();
        });
    }

    /** Render the current frame into triangles for the renderer. */
    public List<ImguiTriangle> render() {
        if (!initialized) {
            return List.of();
        }
        budget.measure(ImGui::render);
        ImDrawData drawData = ImGui.getDrawData();
        if (!drawData.getValid()) {
            return List.of();
        }
        List<ImguiTriangle> out = new ArrayList<>();
        for (int cmdList = 0; cmdList < drawData.getCmdListsCount(); cmdList++) {
            java.nio.ByteBuffer vtxBuffer = drawData.getCmdListVtxBufferData(cmdList);
            java.nio.ByteBuffer idxBuffer = drawData.getCmdListIdxBufferData(cmdList);
            float[] positionsAndUvs = new float[drawData.getCmdListVtxBufferSize(cmdList) * 4];
            int[] colors = new int[drawData.getCmdListVtxBufferSize(cmdList)];
            vtxBuffer.rewind();
            for (int v = 0; v < drawData.getCmdListVtxBufferSize(cmdList); v++) {
                positionsAndUvs[v * 4] = vtxBuffer.getFloat();
                positionsAndUvs[v * 4 + 1] = vtxBuffer.getFloat();
                positionsAndUvs[v * 4 + 2] = vtxBuffer.getFloat();
                positionsAndUvs[v * 4 + 3] = vtxBuffer.getFloat();
                colors[v] = vtxBuffer.getInt();
            }
            short[] indices = new short[drawData.getCmdListIdxBufferSize(cmdList)];
            idxBuffer.rewind();
            for (int i = 0; i < indices.length; i++) {
                indices[i] = idxBuffer.getShort();
            }
            int cmdCount = drawData.getCmdListCmdBufferSize(cmdList);
            for (int cmd = 0; cmd < cmdCount; cmd++) {
                int idxCount = drawData.getCmdListCmdBufferElemCount(cmdList, cmd);
                out.addAll(ImguiDrawBatcher.batch(positionsAndUvs, colors, indices,
                        drawData.getCmdListCmdBufferVtxOffset(cmdList, cmd),
                        drawData.getCmdListCmdBufferIdxOffset(cmdList, cmd), idxCount));
            }
        }
        return out;
    }

    /** Set the display size (called on resize). */
    public void setDisplaySize(ImVec2 size) {
        ImGui.getIO().setDisplaySize(size.x, size.y);
    }

    public void shutdown() {
        if (initialized) {
            glfw.shutdown();
            ImGui.destroyContext();
            initialized = false;
        }
    }
}
