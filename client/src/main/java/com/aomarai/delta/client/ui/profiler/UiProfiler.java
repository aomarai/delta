package com.aomarai.delta.client.ui.profiler;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The in-dev UI profiler (§32.15 "an in-dev UI profiler overlay shows
 * frame cost per panel"; §32.19 UI0 "UI profiler"). Accumulates
 * per-frame render cost and per-panel cost; the dev overlay and the
 * nightly UI-spike capture both read it.
 *
 * <p>Pure accounting: {@code System.nanoTime} around the game-facing
 * render calls, O(1) per call after warm-up, no allocation in the
 * steady state (L74), no logging (L87). Single-threaded use — the
 * render thread only — so no synchronization.
 */
public final class UiProfiler {

    /** Per panel: [totalNanos, count]. */
    private final Map<String, long[]> panels = new LinkedHashMap<>();

    private long frameTotalNanos;
    private long frameMaxNanos;
    private int frameCount;

    private boolean inPanel;
    private String panelName;
    private long panelStartNanos;

    /** Call at the top of the frame under measurement. */
    public void beginFrame(long startNanos) {
        // Bookkeeping only; endFrame does the accounting.
    }

    /** Call at the end of the frame; {@code startNanos} is the frame's begin value. */
    public void endFrame(long startNanos) {
        long delta = System.nanoTime() - startNanos;
        frameTotalNanos += delta;
        if (delta > frameMaxNanos) {
            frameMaxNanos = delta;
        }
        frameCount++;
    }

    /** Start timing a panel's render cost. Nested panels are the caller's bug. */
    public void beginPanel(String name) {
        panelStartNanos = System.nanoTime();
        panelName = name;
        inPanel = true;
    }

    /** End the current panel's timing (no-op when not inside one). */
    public void endPanel() {
        if (!inPanel) {
            return;
        }
        inPanel = false;
        long delta = System.nanoTime() - panelStartNanos;
        long[] stats = panels.computeIfAbsent(panelName, k -> new long[2]);
        stats[0] += delta;
        stats[1]++;
    }

    public int frameCount() {
        return frameCount;
    }

    /** Average UI frame cost in nanos (0 before the first frame). */
    public long avgFrameNanos() {
        return frameCount == 0 ? 0L : frameTotalNanos / frameCount;
    }

    public long maxFrameNanos() {
        return frameMaxNanos;
    }

    public long panelAvgNanos(String name) {
        long[] stats = panels.get(name);
        return stats == null || stats[1] == 0 ? 0L : stats[0] / stats[1];
    }

    public int panelCount(String name) {
        long[] stats = panels.get(name);
        return stats == null ? 0 : (int) stats[1];
    }

    /** The panel with the highest average cost, or empty. */
    public String topPanel() {
        String best = null;
        long bestAvg = -1L;
        for (Map.Entry<String, long[]> e : panels.entrySet()) {
            long[] stats = e.getValue();
            if (stats[1] == 0) {
                continue;
            }
            long avg = stats[0] / stats[1];
            if (avg > bestAvg) {
                bestAvg = avg;
                best = e.getKey();
            }
        }
        return best;
    }

    /** Space-free proof token for harness log lines (greppable). */
    public String proofToken() {
        String top = topPanel();
        return "frames=" + frameCount
                + ",avgNanos=" + avgFrameNanos()
                + ",maxNanos=" + maxFrameNanos()
                + ",top=" + (top == null ? "none"
                        : top + ":" + panelAvgNanos(top));
    }

    /** Drop all samples (test/dev isolation). */
    public void reset() {
        panels.clear();
        frameTotalNanos = 0L;
        frameMaxNanos = 0L;
        frameCount = 0;
        inPanel = false;
        panelName = null;
        panelStartNanos = 0L;
    }
}
