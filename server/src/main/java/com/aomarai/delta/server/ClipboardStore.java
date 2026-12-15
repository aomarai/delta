package com.aomarai.delta.server;

import com.aomarai.delta.DeltaConfig;
import com.aomarai.delta.core.Patch;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

/**
 * The server-held clipboard (#135, §19.5/§19.8): one {@link Clipboard} per
 * actor, keyed by the audit actor id (§25.3 — a player uuid string or
 * {@code "console"}; §19.5 "all commands work from the server console", so
 * the console is a first-class actor). Copying replaces the actor's entry;
 * pasting never mutates it.
 *
 * <p>Backpressure (§21.14) BEFORE storing: a copy is checked against the
 * per-player cap ({@code limits.clipboard_bytes_per_player}, §26.1) and the
 * server-wide cap ({@code limits.clipboard_bytes_global}) against the
 * aggregate; an over-cap copy is rejected with the typed code and the
 * actor's PREVIOUS clipboard survives — the store never evicts to make
 * room (contrast {@link HistoryStore}, which evicts under its cap because
 * edit history must keep recording).
 *
 * <p>Byte accounting mirrors HistoryStore: the serialized patch (§20.3
 * canonical serialization) length. Per-entry object overhead (records, map
 * nodes, shared descriptor references) rides on top as a small constant
 * factor — logical accounting of serialized payload, not heap retention.
 * The cap is thus a server-side memory bound at paste-copy time, and the
 * §21.14 scale estimate (a 1M-block patch ≈ 0.5 MB) keeps the defaults
 * proportional.
 *
 * <p>In-memory only for M7: {@link #DATA_VERSION} and {@code referencedMods}
 * are pre-wired for the persistence format (#137, §20.7), and disk spill is
 * the same documented gap as HistoryStore's (out of scope, not silently
 * expanded). World-lifetime scoping: {@link OpScheduler} clears the store
 * when a server session stops — an integrated server can open another world
 * in-process under the same actor ids, while a dedicated server runs one
 * world per process. Server thread only (hard rule 3): single writer, no
 * locking.
 */
final class ClipboardStore {

    /**
     * The internal clipboard format version (#135 seed; #137 v2): 2.
     * Saved clipboards (§20.7) carry it so a later format can upgrade on
     * load; v1 artifacts are accepted and upgraded in memory (empty blob
     * map, versions resolved at load) — the documented upgrade path.
     */
    static final int DATA_VERSION = 2;

    /** Put succeeded (stored, replacing any previous clipboard). */
    static final int STORED = 0;

    /**
     * Put refused: the copy itself exceeds the per-player cap. The previous
     * clipboard survives (§21.14 back-pressure). Maps to the typed
     * E_TOO_LARGE rejection at the command layer.
     */
    static final int NOT_RECORDED_OVER_CAP = -1;

    /**
     * Put refused: the server-wide aggregate cap would be exceeded. Nothing
     * changed — the previous clipboards (including this actor's) survive.
     * Maps to the typed E_TOO_LARGE rejection at the command layer.
     */
    static final int REJECTED_GLOBAL_CAP = -2;

    /**
     * One actor's clipboard (§20.7 fields): the captured patch plus its
     * metadata. {@code originX/Y/Z} are the world coordinates of the copy
     * region's minimum corner — the anchor every paste transform composes
     * around ({@link ClipboardTransforms}). {@code dimension} is where the
     * copy was taken — informational; paste applies in the CURRENT
     * dimension (§19.8 cross-dimension paste). {@code referencedMods} lists
     * the non-minecraft namespaces the descriptors name (§20.7 "mods and
     * versions referenced"); {@code referencedModVersions} is the
     * loader-reported version list parallel to it (#137), {@value
     * ClipboardMetadata#UNKNOWN_VERSION} when the loader cannot answer.
     * {@code blockEntities} carries the §4.5 captured blobs (full-metadata
     * snapshots, world positions) — paste writes them back after the
     * state; a v1 clipboard carries empty ones (the upgrade path).
     */
    record Clipboard(Patch patch, int originX, int originY, int originZ, String dimension,
            long createdMillis, String author, int dataVersion, List<String> referencedMods,
            List<String> referencedModVersions, Map<BlockPos, CompoundTag> blockEntities) {

        Clipboard {
            referencedMods = List.copyOf(referencedMods);
            referencedModVersions = List.copyOf(referencedModVersions);
            blockEntities = Map.copyOf(blockEntities);
        }

        /** The v1-shape constructor: no blobs, no versions (#137 upgrade). */
        Clipboard(Patch patch, int originX, int originY, int originZ, String dimension,
                long createdMillis, String author, int dataVersion,
                List<String> referencedMods) {
            this(patch, originX, originY, originZ, dimension, createdMillis, author,
                    dataVersion, referencedMods, List.of(), Map.of());
        }
    }

    /** A stored clipboard with its byte size (§21.14 accounting). */
    record Stored(Clipboard clipboard, long sizeBytes) {}

    /**
     * The live store: caps read from config at every put (#47 pattern —
     * §26.1 tuning takes effect without a restart), like {@link
     * HistoryStore#INSTANCE}.
     */
    static final ClipboardStore INSTANCE = new ClipboardStore(
            () -> DeltaConfig.CLIPBOARD_BYTES_PER_PLAYER.get(),
            () -> DeltaConfig.CLIPBOARD_BYTES_GLOBAL.get());

    private final HashMap<String, Stored> byActor = new HashMap<>();
    private final LongSupplier perPlayerCap;
    private final LongSupplier globalCap;
    private long globalBytes;

    /** Test seam: injected caps instead of config (§21.9 determinism). */
    ClipboardStore(LongSupplier perPlayerCap, LongSupplier globalCap) {
        this.perPlayerCap = perPlayerCap;
        this.globalCap = globalCap;
    }

    /**
     * Stores the clipboard, replacing the actor's previous entry. The caps
     * are checked against the POST-replacement aggregate (§21.14: back
     * pressure BEFORE storing, never eviction-to-make-room), so an
     * oversized copy leaves every existing clipboard untouched.
     *
     * @return {@link #STORED}, {@link #NOT_RECORDED_OVER_CAP} or
     *     {@link #REJECTED_GLOBAL_CAP}
     */
    int put(String actor, Clipboard clipboard) {
        long size = sizeOf(clipboard);
        Stored previous = byActor.get(actor);
        long previousSize = previous != null ? previous.sizeBytes() : 0L;
        if (size > perPlayerCap.getAsLong()) {
            return NOT_RECORDED_OVER_CAP;
        }
        long candidate = globalBytes - previousSize + size;
        if (candidate > globalCap.getAsLong()) {
            return REJECTED_GLOBAL_CAP;
        }
        byActor.put(actor, new Stored(clipboard, size));
        globalBytes = candidate;
        return STORED;
    }

    /** The actor's clipboard, or empty when they never copied (§19.8). */
    Optional<Clipboard> get(String actor) {
        Stored stored = byActor.get(actor);
        return stored != null ? Optional.of(stored.clipboard()) : Optional.empty();
    }

    /**
     * Serialized-payload byte size (§20.3 canonical form) plus every
     * block-entity blob's serialized length (§21.14: the clipboard
     * retains contents too) — the same accounting HistoryStore uses for
     * patches, so the two caps compare like for like. A v1 clipboard
     * (empty blob map) costs exactly the patch bytes.
     */
    static long sizeOf(Clipboard clipboard) {
        long patchBytes = clipboard.patch().serialize().length;
        if (clipboard.blockEntities().isEmpty()) {
            return patchBytes;
        }
        return patchBytes + ClipboardMetadata.blobBytes(clipboard.blockEntities());
    }

    /** Server-wide resident clipboard bytes (§21.14 aggregate; audit). */
    long totalBytes() {
        return globalBytes;
    }

    /** Actors with a stored clipboard — the global-cap denominator (audit). */
    int trackedActors() {
        return byActor.size();
    }

    /** Drops every clipboard and zeroes the aggregate (world-lifetime scoping). */
    void clear() {
        byActor.clear();
        globalBytes = 0L;
    }
}
