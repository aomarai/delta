package com.aomarai.delta.network;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The in-JVM structured-feedback bridge (#151, §32.12): side-safe
 * producers enqueue per player — payload handlers on the main thread, the
 * {@code EditCommands} bridge on the server thread — and the client
 * drains on the main thread. Singleplayer shares one JVM, so the server
 * thread's command-channel events reach the client UI without a wire
 * payload; on a dedicated server the enqueue side simply never runs (the
 * payloads still travel).
 *
 * <p>Thread safety: each player's deque is synchronized on itself; the
 * {@link ConcurrentHashMap} only routes. Bounded at {@link
 * #MAX_PER_PLAYER} events per player — when full the OLDEST is dropped
 * (stale UI events are less harmful than a lost toast, and the queue is
 * never load-bearing for world state: every event is a pure projection).
 */
public final class DeltaFeedbackQueue {

    /** Per-player bound; overflow drops the oldest event. */
    public static final int MAX_PER_PLAYER = 128;

    private static final ConcurrentHashMap<UUID, ArrayDeque<DeltaFeedback>> BY_PLAYER =
            new ConcurrentHashMap<>();

    /** Enqueue one event for {@code player}; never blocks the producer. */
    public static void offer(UUID player, DeltaFeedback event) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(event, "event");
        ArrayDeque<DeltaFeedback> deque =
                BY_PLAYER.computeIfAbsent(player, key -> new ArrayDeque<>());
        synchronized (deque) {
            while (deque.size() >= MAX_PER_PLAYER) {
                deque.pollFirst(); // drop oldest (§32.12: UI events are ephemeral)
            }
            deque.addLast(event);
        }
    }

    /** Pop every pending event for {@code player}, in enqueue order. */
    public static List<DeltaFeedback> drain(UUID player) {
        ArrayDeque<DeltaFeedback> deque = BY_PLAYER.get(player);
        if (deque == null) {
            return List.of();
        }
        synchronized (deque) {
            if (deque.isEmpty()) {
                return List.of();
            }
            List<DeltaFeedback> out = new ArrayList<>(deque.size());
            out.addAll(deque);
            deque.clear();
            return out;
        }
    }

    /** Events waiting for {@code player} (test/diagnostic observation). */
    public static int pending(UUID player) {
        ArrayDeque<DeltaFeedback> deque = BY_PLAYER.get(player);
        if (deque == null) {
            return 0;
        }
        synchronized (deque) {
            return deque.size();
        }
    }

    /** Drop {@code player}'s pending events (player logout hygiene). */
    public static void clear(UUID player) {
        ArrayDeque<DeltaFeedback> deque = BY_PLAYER.get(player);
        if (deque == null) {
            return;
        }
        synchronized (deque) {
            deque.clear();
        }
    }

    /** Test-only: drop every player's queue. */
    public static void clearAllForTests() {
        BY_PLAYER.clear();
    }

    private DeltaFeedbackQueue() {}
}
