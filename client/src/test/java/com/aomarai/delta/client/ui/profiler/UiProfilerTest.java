package com.aomarai.delta.client.ui.profiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The §32.15 in-dev UI profiler's accounting contract — what the
 * UI-spike capture reads to record the performance-budget numbers.
 */
class UiProfilerTest {

    @Test
    void framesAccumulate() {
        UiProfiler profiler = new UiProfiler();
        long t0 = System.nanoTime();
        profiler.beginFrame(t0);
        profiler.endFrame(t0);
        profiler.endFrame(System.nanoTime());
        assertEquals(2, profiler.frameCount());
        assertTrue(profiler.avgFrameNanos() >= 0);
        assertTrue(profiler.maxFrameNanos() >= 0);
    }

    @Test
    void panelsAccumulatePerName() {
        UiProfiler profiler = new UiProfiler();
        profiler.beginPanel("shell");
        burn(50_000);
        profiler.endPanel();
        profiler.beginPanel("shell");
        burn(50_000);
        profiler.endPanel();
        assertEquals(2, profiler.panelCount("shell"));
        assertTrue(profiler.panelAvgNanos("shell") > 0,
                "measured, not guessed (L78)");
        assertEquals(0, profiler.panelCount("unknown"));
        assertEquals(0, profiler.panelAvgNanos("unknown"));
    }

    @Test
    void topPanelIsTheBusiest() {
        UiProfiler profiler = new UiProfiler();
        profiler.beginPanel("quiet");
        burn(20_000);
        profiler.endPanel();
        profiler.beginPanel("busy");
        burn(400_000);
        profiler.endPanel();
        assertEquals("busy", profiler.topPanel());
    }

    @Test
    void endPanelOutsideAPanelIsANoOp() {
        UiProfiler profiler = new UiProfiler();
        profiler.endPanel();
        assertEquals(0, profiler.panelCount("x"));
        assertNull(profiler.topPanel());
    }

    @Test
    void proofTokenIsSpaceFreeAndGreppable() {
        UiProfiler profiler = new UiProfiler();
        profiler.beginFrame(System.nanoTime());
        profiler.beginPanel("p");
        burn(10_000);
        profiler.endPanel();
        profiler.endFrame(System.nanoTime());
        String token = profiler.proofToken();
        assertFalse(token.contains(" "), token);
        assertTrue(token.startsWith("frames=1,"), token);
        assertTrue(token.contains("avgNanos="), token);
        assertTrue(token.contains("top=p:"), token);
    }

    @Test
    void resetClearsEverything() {
        UiProfiler profiler = new UiProfiler();
        profiler.beginFrame(System.nanoTime());
        profiler.endFrame(System.nanoTime());
        profiler.reset();
        assertEquals(0, profiler.frameCount());
        assertEquals(0, profiler.avgFrameNanos());
        assertNull(profiler.topPanel());
    }

    private static long burn(int iterations) {
        long acc = 0;
        for (int i = 0; i < iterations; i++) {
            acc += i * 31L;
        }
        return acc;
    }
}
