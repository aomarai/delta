package com.aomarai.delta.client.edit.dispatch;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The priority input-dispatch chain (M10, #221). Handlers are registered
 * under a stage name; dispatch walks the fixed stage order, skipping
 * stages with no handler. {@link ActionResult#USED_STOP} short-circuits;
 * {@link ActionResult#USED_CONT} and {@link ActionResult#NOT_HANDLED}
 * continue to the next stage.
 *
 * <p>Reentrancy: a handler may not be entered twice for the same event.
 * The guard is per-dispatch (a depth flag), so a handler that tries to
 * dispatch again is rejected with {@link IllegalStateException} rather
 * than recursing.
 *
 * <p>Statistics are opt-in (debug flag): per-stage hit counts and stop
 * counts, read via {@link #stats()}.
 */
public final class DispatchChain {

    /** Fixed stage order: first match wins for stop semantics. */
    public static final List<String> STAGE_ORDER = List.of(
            "selection-modify",
            "placement",
            "tool",
            "selection",
            "clipboard",
            "builder-tools",
            "display-entity",
            "marker",
            "general",
            "fallback");

    private final Map<String, ActionHandler> handlers = new LinkedHashMap<>();
    private final Map<String, StageStats> stats = new LinkedHashMap<>();
    private boolean dispatching = false;
    private boolean collectStats = false;

    public void register(String stage, ActionHandler handler) {
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(handler, "handler");
        if (!STAGE_ORDER.contains(stage)) {
            throw new IllegalArgumentException("unknown dispatch stage: " + stage);
        }
        handlers.put(stage, handler);
        if (collectStats) {
            stats.putIfAbsent(stage, new StageStats());
        }
    }

    public void unregister(String stage) {
        handlers.remove(stage);
        stats.remove(stage);
    }

    public void setCollectStats(boolean collectStats) {
        this.collectStats = collectStats;
        if (collectStats) {
            for (String stage : STAGE_ORDER) {
                stats.putIfAbsent(stage, new StageStats());
            }
        }
    }

    /**
     * Dispatch one event through the chain. Returns {@code true} if any
     * handler stopped the chain (consumed the event); {@code false} if
     * every handler fell through.
     */
    public boolean dispatch(EditEvent event) {
        Objects.requireNonNull(event, "event");
        if (dispatching) {
            throw new IllegalStateException("reentrant dispatch of " + event);
        }
        dispatching = true;
        try {
            for (String stage : STAGE_ORDER) {
                ActionHandler handler = handlers.get(stage);
                if (handler == null) {
                    continue;
                }
                ActionResult result = handler.handle(event);
                if (collectStats) {
                    StageStats s = stats.computeIfAbsent(stage, k -> new StageStats());
                    s.record(result);
                }
                if (result == ActionResult.USED_STOP) {
                    return true;
                }
            }
            return false;
        } finally {
            dispatching = false;
        }
    }

    /** Per-stage statistics, only populated when stats collection is on. */
    public Map<String, StageStats> stats() {
        return Map.copyOf(stats);
    }

    /** Mutable counters for one stage. */
    public static final class StageStats {
        private long handled;
        private long stopped;

        void record(ActionResult result) {
            handled++;
            if (result == ActionResult.USED_STOP) {
                stopped++;
            }
        }

        public long handled() {
            return handled;
        }

        public long stopped() {
            return stopped;
        }
    }

    /** Snapshot of registered stage names, in dispatch order. */
    public List<String> registeredStages() {
        List<String> out = new ArrayList<>();
        for (String stage : STAGE_ORDER) {
            if (handlers.containsKey(stage)) {
                out.add(stage);
            }
        }
        return List.copyOf(out);
    }
}
