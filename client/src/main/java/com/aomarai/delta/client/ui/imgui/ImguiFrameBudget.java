package com.aomarai.delta.client.ui.imgui;

import org.jspecify.annotations.NullMarked;

/**
 * The ImGui UI frame budget (M11, #228): one UI frame must cost
 * under 1 ms. Measured with {@link System#nanoTime} around the
 * backend's frame; the backend records the last frame's cost and
 * the proof window displays it.
 */
@NullMarked
public final class ImguiFrameBudget {

    /** Budget: 1 ms per UI frame, in nanoseconds. */
    public static final long BUDGET_NANOS = 1_000_000L;

    private long lastFrameNanos = 0;

    public void recordFrame(long nanos) {
        lastFrameNanos = nanos;
    }

    /** Run {@code frame} and record its duration. */
    public void measure(Runnable frame) {
        long start = System.nanoTime();
        frame.run();
        recordFrame(System.nanoTime() - start);
    }

    public long lastFrameNanos() {
        return lastFrameNanos;
    }

    public boolean withinBudget() {
        return lastFrameNanos <= BUDGET_NANOS;
    }

    public double lastFrameMillis() {
        return lastFrameNanos / 1_000_000.0;
    }
}
