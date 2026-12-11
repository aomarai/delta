package com.aomarai.delta.server;

import com.aomarai.delta.DeltaConfig;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.LongSupplier;
import net.minecraft.nbt.CompoundTag;

/**
 * Per-player edit history (§8.2): a stack of captured inverses, newest
 * last, under a byte cap ({@code limits.history_bytes_per_player}, §26.1
 * "tens of MB"; disk spill and compaction are out of M3 scope). Recording
 * evicts oldest entries until the retained total fits the cap and returns
 * how many it dropped, so the caller can surface §8.2's "visible notice":
 * an audit line plus a player-facing message key (§22.7). An entry that
 * alone exceeds the cap evicts itself — the cap is absolute, and the
 * notice says the edit is not undoable.
 *
 * <p>Byte accounting per entry: the serialized inverse patch (the same
 * FormatIO wire bytes the network carries) + block-entity blob sizes
 * ({@link CompoundTag#sizeInBytes()}) + 8 bytes per section fingerprint.
 * Changed positions are not stored separately: they are exactly the
 * inverse patch's non-KEEP locals (§20.3 identity).
 *
 * <p>Console edits record nothing (no owner UUID; §19.5 trusted operator
 * channel). History is in-memory only for M3 (§8.2 "in memory"; §8.4 and
 * ADR-08 leave restart persistence an open question). World-lifetime
 * scoping: {@link OpScheduler} clears the store when a server session
 * stops — an integrated server can open another world in-process under
 * the same player UUIDs, while a dedicated server runs one world per
 * process. Server thread only (hard rule 3): single writer, no locking.
 */
final class HistoryStore {

    /** Production instance: the cap is read from config at each record. */
    static final HistoryStore INSTANCE = new HistoryStore(
            () -> DeltaConfig.HISTORY_BYTES_PER_PLAYER.getAsInt());

    /**
     * One recorded edit: what changed, for whom, when, and its byte cost
     * under the cap accounting. The requestId, fingerprints, blobs and
     * block count live on the capture itself.
     */
    record Entry(UUID owner, InverseCapture capture, long recordedNanos, long sizeBytes) {}

    private final HashMap<UUID, ArrayDeque<Entry>> byPlayer = new HashMap<>();

    /** Cap source, read per record: config edits take effect live (§26.1). */
    private final LongSupplier capBytes;

    HistoryStore(LongSupplier capBytes) {
        this.capBytes = capBytes;
    }

    /**
     * Records a completed (or partially completed) edit for its owner,
     * then evicts oldest entries until the stack fits the cap.
     *
     * @return how many entries were evicted (0 = nothing dropped)
     */
    int record(UUID owner, InverseCapture capture) {
        ArrayDeque<Entry> stack = byPlayer.computeIfAbsent(owner, k -> new ArrayDeque<>());
        stack.addLast(new Entry(owner, capture, System.nanoTime(), sizeOf(capture)));
        long total = 0;
        for (Entry entry : stack) {
            total += entry.sizeBytes();
        }
        int evicted = 0;
        while (total > capBytes.getAsLong() && !stack.isEmpty()) {
            total -= stack.removeFirst().sizeBytes();
            evicted++;
        }
        return evicted;
    }

    /** Oldest-first view of one player's history; empty when unknown. */
    List<Entry> entries(UUID owner) {
        ArrayDeque<Entry> stack = byPlayer.get(owner);
        return stack == null ? List.of() : List.copyOf(stack);
    }

    /** Drops all history — called when a server session stops (#60). */
    void clear() {
        byPlayer.clear();
    }

    /** Serialized patch + blob sizes + fingerprint slots (§8.2 accounting). */
    private static long sizeOf(InverseCapture capture) {
        long size = capture.inverse().serialize().length;
        for (CompoundTag blob : capture.blockEntities().values()) {
            size += blob.sizeInBytes();
        }
        return size + 8L * capture.fingerprints().size();
    }
}
