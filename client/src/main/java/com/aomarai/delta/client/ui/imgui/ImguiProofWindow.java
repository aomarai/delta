package com.aomarai.delta.client.ui.imgui;

import imgui.ImGui;
import org.jspecify.annotations.NullMarked;

/**
 * The spike proof window (M11, #228): a small ImGui window over the
 * live world proving the backend end-to-end — input, font atlas,
 * draw-data translation, vanilla-pass rendering, and the measured
 * frame budget. Gated behind the {@code delta.imguiSpike} system
 * property so the default shell is untouched.
 */
@NullMarked
public final class ImguiProofWindow {

    private final float[] sliderValue = {0.5f};

    public static boolean enabled() {
        return Boolean.getBoolean("delta.imguiSpike");
    }

    /** Draw the proof window for one frame. */
    public void draw(ImguiBackend backend) {
        if (ImGui.begin("Delta ImGui Spike")) {
            ImGui.text("Backend: vanilla GLFW input + vanilla render passes");
            ImGui.text("Frame budget: 1.0 ms (measured: "
                    + String.format("%.3f", backend.budget().lastFrameMillis())
                    + " ms, within budget: " + backend.budget().withinBudget() + ")");
            ImGui.sliderFloat("Slider", sliderValue, 0.0f, 1.0f);
            ImGui.text("Slider value: " + sliderValue[0]);
        }
        ImGui.end();
    }

    public float sliderValue() {
        return sliderValue[0];
    }
}
