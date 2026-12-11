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
 * an audit line plus a player-facing message key (§22.7). An entry whose
 * own size exceeds the cap is never recorded — retained history survives —
 * and the caller notices that this edit is not undoable.
 *
 * <p>Byte accounting per entry: the serialized inverse patch (FormatIO
 * output — §20.3's canonical serialization; today's wire protocol carries
 * selections and parameters, not patches) + block-entity blob sizes
 * ({@link CompoundTag#sizeInBytes()}) + 8 bytes per section fingerprint.
 * Changed positions are not stored separately: they are exactly the
 * inverse patch's non-KEEP locals (§20.3 identity). The cap is thus a
 * logical accounting of serialized payload, not heap retention: per-entry
 * object overhead (records, deque nodes, shared descriptor references)
 * rides on top as a small constant factor.
 *
 * <p>Console edits record nothing (no owner UUID; §19.5 trusted operator
 * channel). History is in-memory only for M3 (§8.2 "in memory"; §8.4 and
 * ADR-08 leave restart persistence an open question). World-lifetime
 * scoping: {@link OpScheduler} drops in-flight jobs and clears the store
 * when a server session stops — an integrated server can open another
 * world in-process under the same player UUIDs, while a dedicated server
 * runs one world per process. Server thread only (hard rule 3): single
 * writer, no locking.
 */
final class HistoryStore {

    /**
     * {@link #record} outcome: the entry's own size exceeded the cap, so
     * nothing was recorded and nothing was evicted.
     */
    static final int NOT_RECORDED = -1;

    /** Production instance: the cap is read from config at each record. */
    static final HistoryStore INSTANCE = new HistoryStore(
            () -> DeltaConfig.HISTORY_BYTES_PER_PLAYER.getAsInt());

    /**
     * One recorded edit: what changed, for whom, when, and its byte cost
     * under the cap accounting. The requestId, fingerprints, blobs and
     * block count live on the capture itself.
     */
    record Entry(UUID owner, InverseCapture capture, long recordedNanos, long sizeBytes) {}

    /** One player's stack plus its running byte total (no rescan per record). */
    private static final class PlayerStack {
        final ArrayDeque<Entry> entries = new ArrayDeque<>();
        long totalBytes;
    }

    private final HashMap<UUID, PlayerStack> byPlayer = new HashMap<>();

    /** Cap source, read per record: config edits take effect live (§26.1). */
    private final LongSupplier capBytes;

    HistoryStore(LongSupplier capBytes) {
        this.capBytes = capBytes;
    }

    /**
     * Records a completed (or partially completed) edit for its owner,
     * then evicts oldest entries until the stack fits the cap. An entry
     * larger than the cap alone is rejected without touching retained
     * history.
     *
     * @return how many entries were evicted (0 = nothing dropped), or
     *         {@link #NOT_RECORDED} when the new entry exceeded the cap
     */
    int record(UUID owner, InverseCapture capture) {
        long cap = capBytes.getAsLong();
        long size = sizeOf(capture);
        if (size > cap) {
            return NOT_RECORDED;
        }
        PlayerStack stack = byPlayer.computeIfAbsent(owner, k -> new PlayerStack());
        stack.entries.addLast(new Entry(owner, capture, System.nanoTime(), size));
        stack.totalBytes += size;
        int evicted = 0;
        while (stack.totalBytes > cap && !stack.entries.isEmpty()) {
            stack.totalBytes -= stack.entries.removeFirst().sizeBytes();
            evicted++;
        }
        if (stack.entries.isEmpty()) {
            byPlayer.remove(owner); // never retain an empty stack
        }
        return evicted;
    }

    /** Oldest-first view of one player's history; empty when unknown. */
    List<Entry> entries(UUID owner) {
        PlayerStack stack = byPlayer.get(owner);
        return stack == null ? List.of() : List.copyOf(stack.entries);
    }

    /** Drops all history — called when a server session stops (#60). */
    void clear() {
        byPlayer.clear();
    }

    /**
     * Serialized patch + blob sizes + fingerprint slots (§8.2 accounting).
     * {@code serialize()} runs once per recorded edit — transient buffers
     * proportional to patch size, bounded by the limits that gate apply —
     * and the exact wire size is the accounting the issue mandates (#60:
     * "size accounting matches FormatIO output").
     */
    private static long sizeOf(InverseCapture capture) {
        long size = capture.inverse().serialize().length;
        for (CompoundTag blob : capture.blockEntities().values()) {
            size += blob.sizeInBytes();
        }
        return size + 8L * capture.fingerprints().size();
    }
}
