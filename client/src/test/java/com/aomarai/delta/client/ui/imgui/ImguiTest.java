package com.aomarai.delta.client.ui.imgui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The ImGui spike contract (#228): draw-data batching, frame
 * budget, and the proof window gate.
 */
class ImguiTest {

    @Test
    void batcherEmitsTrianglesFromIndices() {
        float[] positions = {
                0, 0, 0, 0, 10, 0, 1, 0, 0, 10, 0, 1,
                20, 20, 0.5f, 0.5f, 30, 30, 1, 1};
        int[] colors = {0xFF000000, 0xFF112233, 0xFF445566, 0xFF778899};
        short[] indices = {0, 1, 2, 1, 2, 3};
        var triangles = ImguiDrawBatcher.batch(positions, colors, indices, 0, 0, 6);
        assertEquals(2, triangles.size());
        assertEquals(0.0f, triangles.get(0).a().x());
        assertEquals(10.0f, triangles.get(0).b().x());
        assertEquals(1.0f, triangles.get(0).b().u());
        assertEquals(0xFF445566, triangles.get(0).c().colorArgb());
        assertEquals(20.0f, triangles.get(1).c().x());
    }

    @Test
    void batcherDropsIncompleteTriangles() {
        float[] positions = {0, 0, 0, 0, 1, 1, 1, 1};
        int[] colors = {1, 2};
        short[] indices = {0, 1};
        assertTrue(ImguiDrawBatcher.batch(positions, colors, indices, 0, 0, 2).isEmpty());
    }

    @Test
    void frameBudgetFlagsSlowFrames() {
        ImguiFrameBudget budget = new ImguiFrameBudget();
        budget.recordFrame(500_000);
        assertTrue(budget.withinBudget());
        assertEquals(0.5, budget.lastFrameMillis(), 1e-9);
        budget.recordFrame(2_000_000);
        assertFalse(budget.withinBudget());
    }

    @Test
    void measureRecordsDuration() {
        ImguiFrameBudget budget = new ImguiFrameBudget();
        budget.measure(() -> {});
        assertTrue(budget.lastFrameNanos() >= 0);
    }

    @Test
    void proofWindowGateDefaultsOff() {
        System.clearProperty("delta.imguiSpike");
        assertFalse(ImguiProofWindow.enabled());
    }
}
