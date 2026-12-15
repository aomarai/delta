package com.aomarai.delta.server;

import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.neoforged.fml.ModList;

/**
 * §20.7 metadata services shared by every clipboard path (#137): the
 * referenced-mod version resolution ("a list of mods AND VERSIONS
 * referenced"), the block-entity blob codec (v2 trailer entries ↔
 * world-coordinate {@link CompoundTag} blobs, §4.5 "serialize the block
 * entity's data to a blob"), and the blob byte accounting (§21.14).
 *
 * <p>The blob bytes travel raw through {@link ClipboardArtifact} (a pure
 * class — hard rule 2); parsing and materialization happen HERE, on the
 * server side, under the vanilla {@link NbtAccounter} guards: the byte
 * bounds are enforced by the envelope decode, the accounter bounds the
 * parsed element count (§20.7 hostile-input limits, nesting depth and
 * entity counts).
 *
 * <p>Version resolution queries the mod loader per namespace; a loader
 * that cannot answer (or a namespace that is not a mod at all) yields
 * {@value #UNKNOWN_VERSION} — metadata is informational, never a failure
 * path (§33.11's stance). Callers are command/transfer paths (one-shot),
 * never per-tick loops.
 */
public final class ClipboardMetadata {

    /** The version placeholder when the loader cannot report one. */
    public static final String UNKNOWN_VERSION = "unknown";

    private ClipboardMetadata() {}

    /** The loader-reported version string of a mod namespace, or {@value}. */
    public static String modVersion(String namespace) {
        try {
            return ModList.get().getModContainerById(namespace)
                    .map(container -> container.getModInfo().getVersion().toString())
                    .orElse(UNKNOWN_VERSION);
        } catch (RuntimeException e) {
            // No loader (unit tests), no container, no version: metadata
            // degrades, the clipboard never fails on it.
            return UNKNOWN_VERSION;
        }
    }

    /**
     * The version list parallel to {@code mods} — same order, same length
     * (capture-time and save-time resolution).
     */
    public static List<String> resolveVersions(List<String> mods) {
        List<String> versions = new ArrayList<>(mods.size());
        for (String mod : mods) {
            versions.add(modVersion(mod));
        }
        return List.copyOf(versions);
    }

    /**
     * Materializes v2 trailer entries into world-coordinate blobs: each
     * entry's origin-relative position becomes a {@link BlockPos} and its
     * bytes become a {@link CompoundTag}. A blob the accounter or parser
     * rejects is a typed {@code E_MALFORMED} — the whole artifact fails
     * (partial materialization would silently lose contents, §21.12's
     * "contents are captured" contract).
     */
    public static Map<BlockPos, CompoundTag> materialize(
            List<ClipboardArtifact.BlockEntityEntry> entries,
            int originX, int originY, int originZ) {
        if (entries.isEmpty()) {
            return Map.of();
        }
        HashMap<BlockPos, CompoundTag> blobs = new HashMap<>(entries.size() * 2);
        for (ClipboardArtifact.BlockEntityEntry entry : entries) {
            blobs.put(new BlockPos(entry.x() + originX, entry.y() + originY,
                    entry.z() + originZ),
                    parseBlob(entry.nbt()));
        }
        return Map.copyOf(blobs);
    }

    /**
     * Converts world-coordinate blobs to v2 trailer entries (positions
     * origin-relative, bytes serialized). Deterministic: {@link NbtIo}
     * writes tags in canonical order, so re-import is byte-stable.
     */
    public static List<ClipboardArtifact.BlockEntityEntry> entriesOf(Map<BlockPos, CompoundTag> blobs,
            int originX, int originY, int originZ) {
        if (blobs.isEmpty()) {
            return List.of();
        }
        List<ClipboardArtifact.BlockEntityEntry> entries = new ArrayList<>(blobs.size());
        for (Map.Entry<BlockPos, CompoundTag> blob : blobs.entrySet()) {
            BlockPos pos = blob.getKey();
            entries.add(new ClipboardArtifact.BlockEntityEntry(
                    pos.getX() - originX, pos.getY() - originY, pos.getZ() - originZ,
                    serializeBlob(blob.getValue())));
        }
        return List.copyOf(entries);
    }

    /**
     * Total serialized blob bytes (§21.14 accounting — the store counts
     * what the clipboard retains, contents included).
     */
    public static long blobBytes(Map<BlockPos, CompoundTag> blobs) {
        if (blobs.isEmpty()) {
            return 0L;
        }
        long total = 0L;
        for (CompoundTag blob : blobs.values()) {
            total += serializeBlob(blob).length;
        }
        return total;
    }

    /**
     * Parses one blob under the vanilla accounter (byte-bounded input,
     * element-count and depth guarded): typed rejections only (§22.6).
     */
    static CompoundTag parseBlob(byte[] nbt) {
        try (DataInputStream data = new DataInputStream(new ByteArrayInputStream(nbt))) {
            // The accounter quota rides the envelope's byte bound with the
            // SAME overhead vanilla's reader charges on top of the raw
            // bytes: 48 per compound, ~40 per entry (4 per named tag, 36
            // per map insert, …) — a 1:1 quota rejects well-formed blobs.
            // The 8× headroom plus a small-blob floor keeps the accounter
            // a parse-SHAPE guard (depth 512, collection pre-allocation);
            // the byte bound itself is the envelope decode's job (§20.7).
            return NbtIo.read(data, NbtAccounter.create(nbt.length * 8L + 4096L));
        } catch (IOException | RuntimeException | Error e) {
            // Hostile input is a REJECTION, never a crash (§20.7): besides
            // the typed IO/runtime shapes, vanilla's own diagnostics path
            // (readTagSafe → CrashReport → SharedConstants) needs the mod
            // loader — outside one it fails as an ExceptionInInitializer-
            // Error on the same unparseable bytes. Either way the blob did
            // not parse; the typed code is the contract.
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "block-entity blob unparseable: " + e);
        }
    }

    private static byte[] serializeBlob(CompoundTag tag) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(64);
            try (DataOutputStream data = new DataOutputStream(out)) {
                NbtIo.write(tag, data);
            }
            return out.toByteArray();
        } catch (IOException e) {
            // An in-memory NBT stream cannot fail on IO; a serialization
            // failure here is an internal fault (§22.6), never a crash.
            throw new DeltaException(ErrorCode.E_INTERNAL,
                    "block-entity blob serialization failed: " + e);
        }
    }
}
