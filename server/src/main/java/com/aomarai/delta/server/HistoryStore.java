package com.aomarai.delta.server;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

/**
 * Per-player edit history (§8.2): a stack of captured inverses, newest
 * last. #59 scope: append and read — the byte cap, drop-oldest-with-notice
 * eviction and size accounting land with #60; the undo command pops
 * entries with #61.
 *
 * <p>Console edits record nothing (no owner UUID; §19.5 trusted operator
 * channel). History is in-memory only for M3 (§8.2 "in memory"; §8.4 and
 * ADR-08 leave restart persistence an open question). World-lifetime
 * scoping (clearing when a server stops) lands with #60: a dedicated
 * server runs one world per process, but an integrated server can open
 * another world in-process under the same player UUIDs. Server thread
 * only (hard rule 3): single writer, no locking.
 */
final class HistoryStore {

    static final HistoryStore INSTANCE = new HistoryStore();

    /** One recorded edit: what changed, for whom, and when (§25.3 audit). */
    record Entry(UUID owner, InverseCapture capture, long recordedNanos) {}

    private final HashMap<UUID, ArrayDeque<Entry>> byPlayer = new HashMap<>();

    private HistoryStore() {}

    /** Records a completed (or partially completed) edit for its owner. */
    void record(UUID owner, InverseCapture capture) {
        byPlayer.computeIfAbsent(owner, k -> new ArrayDeque<>())
                .addLast(new Entry(owner, capture, System.nanoTime()));
    }

    /** Oldest-first view of one player's history; empty when unknown. */
    List<Entry> entries(UUID owner) {
        ArrayDeque<Entry> stack = byPlayer.get(owner);
        return stack == null ? List.of() : List.copyOf(stack);
    }
}
