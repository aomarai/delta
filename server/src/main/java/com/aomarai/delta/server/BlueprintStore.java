package com.aomarai.delta.server;

import com.aomarai.delta.DeltaConfig;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.server.ClipboardArtifact.BlockEntityEntry;
import com.aomarai.delta.server.ClipboardArtifact.Decoded;
import com.aomarai.delta.server.ClipboardStore.Clipboard;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Server-side blueprint persistence (#137, §20.7): the internal format
 * saved to disk and loaded back — "a patch plus an origin point, a
 * creation timestamp, an author, the data version, and a list of mods and
 * versions referenced. This is the format used for saving and for the
 * server-held clipboard."
 *
 * <p>Layout (world-scoped, under the level root):
 *
 * <pre>
 * &lt;world&gt;/delta/blueprints/
 *   index.json          the name → storage catalog (Gson, pretty-printed)
 *   bp-&lt;32 hex&gt;.dlc1    one saved clipboard per entry
 * </pre>
 *
 * <p>The FILE bytes are the v2 {@link ClipboardArtifact} envelope (patch,
 * origin, dimension, block-entity blobs, mod versions); the index carries
 * the rest of the §20.7 metadata (created timestamp, author) plus the
 * byte count for reporting. A v1 envelope loads through the documented
 * upgrade path (empty blobs, versions resolved from the loader).
 *
 * <p><b>Server-generated storage names</b> (§20.7 :1789-1790: "File names
 * provided by clients are never used to build server file paths; the
 * server generates its own storage names"): the user-chosen name is an
 * index KEY only — the file name is always {@code bp-<random hex>}.
 * Saving an existing name overwrites its entry and file; the load path
 * enforces the same §20.7 hostile limits as the upload transfer (decompressed
 * cap, block-entity count and blob caps) before the store cap decides
 * acceptance.
 *
 * <p>Threading: command-context (server thread) only — one writer, no
 * locking, the {@link ClipboardStore} pattern. Every failure surfaces as
 * a typed {@link DeltaException} (§22.6): E_TOO_LARGE for an oversized
 * file, E_VERSION for a future data version, E_MALFORMED for a corrupt
 * envelope, E_INTERNAL for an IO failure.
 */
final class BlueprintStore {

    /** The production instance: config-read-at-use-time caps (#47 pattern). */
    static final BlueprintStore INSTANCE = new BlueprintStore(
            DeltaConfig.UPLOAD_ARTIFACT_BYTES::get,
            DeltaConfig.UPLOAD_DECOMPRESSED_BYTES::get,
            DeltaConfig.SCHEMATIC_MAX_BLOCK_ENTITIES::get,
            DeltaConfig.SCHEMATIC_MAX_BLOB_BYTES::get);

    /** The world-scoped directory name under the level root. */
    static final String DIR_NAME = "delta/blueprints";

    /** The catalog file inside {@link #DIR_NAME}. */
    static final String INDEX_FILE = "index.json";

    /** Saved-envelope file extension (§20.7 internal format, "DLC1"). */
    static final String EXTENSION = ".dlc1";

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** A completed save: the user name, the generated storage name, bytes. */
    record Saved(String name, String storage, long bytes) {}

    /** The index catalog: user name → entry (§20.7 metadata the file lacks). */
    static final class Index {
        Map<String, Entry> entries = new LinkedHashMap<>();
    }

    /** One catalog entry (Gson plain fields — reflection, classpath runtime). */
    static final class Entry {
        String storage;
        long createdMillis;
        long savedMillis;
        String actor;
        long bytes;
    }

    private final LongSupplier artifactCapBytes;
    private final LongSupplier decompressedCapBytes;
    private final LongSupplier blockEntitiesCap;
    private final LongSupplier blobBytesCap;

    /** Test seam: injected caps instead of config (§21.9 determinism). */
    BlueprintStore(LongSupplier artifactCapBytes, LongSupplier decompressedCapBytes,
            LongSupplier blockEntitiesCap, LongSupplier blobBytesCap) {
        this.artifactCapBytes = artifactCapBytes;
        this.decompressedCapBytes = decompressedCapBytes;
        this.blockEntitiesCap = blockEntitiesCap;
        this.blobBytesCap = blobBytesCap;
    }

    /**
     * Saves the clipboard under the user-chosen name: encodes the v2
     * envelope, writes it atomically under a generated storage name, then
     * records the catalog entry. A corrupt or unwritable disk surfaces as
     * typed E_INTERNAL; a failed write leaves the previous file intact
     * (the move is the commit point).
     */
    Saved save(MinecraftServer server, String name, String actor, Clipboard clip) {
        return save(directory(server), name, actor, clip);
    }

    /** The directory-rooted core (the seam bare-JVM tests drive). */
    Saved save(Path dir, String name, String actor, Clipboard clip) {
        try {
            Files.createDirectories(dir);
            Index index = readIndex(dir);
            Entry existing = index.entries.get(name);
            String storage = existing != null ? existing.storage : freshStorageName(dir);
            Path file = dir.resolve(storage + EXTENSION);
            List<BlockEntityEntry> entries = ClipboardMetadata.entriesOf(clip.blockEntities(),
                    clip.originX(), clip.originY(), clip.originZ());
            byte[] envelope = ClipboardArtifact.encode(ClipboardArtifact.FORMAT_INTERNAL,
                    ClipboardStore.DATA_VERSION, clip.originX(), clip.originY(),
                    clip.originZ(), clip.dimension(), clip.patch(), entries,
                    clip.referencedModVersions());
            Path tmp = dir.resolve(storage + EXTENSION + ".tmp");
            Files.write(tmp, envelope, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            try {
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException atomicUnsupported) {
                // A filesystem without atomic moves still gets the file —
                // the rename is best-effort, the write is the content.
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            Entry entry = new Entry();
            entry.storage = storage;
            entry.createdMillis = clip.createdMillis();
            entry.savedMillis = System.currentTimeMillis();
            entry.actor = actor;
            entry.bytes = envelope.length;
            index.entries.put(name, entry);
            writeIndex(dir, index);
            return new Saved(name, storage, envelope.length);
        } catch (IOException | RuntimeException e) {
            throw new DeltaException(ErrorCode.E_INTERNAL, "blueprint save failed: " + e);
        }
    }

    /**
     * Loads the named blueprint into a store-shaped clipboard, or null
     * when the name (or its file) is unknown. The envelope parses under
     * the §20.7 caps; the record is stamped with the CURRENT data version
     * (a v1 file upgrades in memory), and the author/timestamp come from
     * the catalog entry.
     */
    Clipboard load(MinecraftServer server, String name) {
        return load(directory(server), name);
    }

    /** The directory-rooted core (the seam bare-JVM tests drive). */
    Clipboard load(Path dir, String name) {
        Index index;
        byte[] envelope;
        Entry entry;
        try {
            index = readIndex(dir);
            entry = index.entries.get(name);
            if (entry == null) {
                return null;
            }
            Path file = dir.resolve(entry.storage + EXTENSION);
            if (!Files.isRegularFile(file)) {
                // Index/file divergence (a removed file): the name is
                // unknown until the catalog is repaired.
                return null;
            }
            long size = Files.size(file);
            if (size > artifactCapBytes.getAsLong()) {
                throw new DeltaException(ErrorCode.E_TOO_LARGE,
                        "blueprint file " + size + " bytes exceeds cap "
                                + artifactCapBytes.getAsLong());
            }
            envelope = Files.readAllBytes(file);
        } catch (DeltaException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new DeltaException(ErrorCode.E_INTERNAL, "blueprint load failed: " + e);
        }
        return toClipboard(entry, envelope);
    }

    /** The world-scoped blueprint directory. */
    static Path directory(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve(DIR_NAME);
    }

    private Clipboard toClipboard(Entry entry, byte[] envelope) {
        Decoded decoded;
        try {
            decoded = ClipboardArtifact.decode(envelope, decompressedCapBytes.getAsLong(),
                    (int) Math.min(blockEntitiesCap.getAsLong(), (long) Integer.MAX_VALUE),
                    blobBytesCap.getAsLong());
        } catch (DeltaException e) {
            throw new DeltaException(e.code(), "blueprint artifact: " + e.getMessage());
        }
        if (decoded.dataVersion() > ClipboardStore.DATA_VERSION) {
            throw new DeltaException(ErrorCode.E_VERSION,
                    "blueprint data version " + decoded.dataVersion() + " > "
                            + ClipboardStore.DATA_VERSION);
        }
        Patch patch = decoded.patch();
        List<String> mods = ClipboardArtifact.referencedModsOf(patch.descriptorTable());
        // §20.7 versions: the envelope carries them; a v1 file resolves
        // them from the loader now (the upgrade path).
        List<String> versions = decoded.referencedModVersions().isEmpty()
                ? ClipboardMetadata.resolveVersions(mods)
                : decoded.referencedModVersions();
        Map<BlockPos, CompoundTag> blobs;
        try {
            blobs = ClipboardMetadata.materialize(decoded.blockEntities(),
                    decoded.originX(), decoded.originY(), decoded.originZ());
        } catch (DeltaException e) {
            throw new DeltaException(e.code(), "blueprint block entities: " + e.getMessage());
        }
        return new Clipboard(patch, decoded.originX(), decoded.originY(), decoded.originZ(),
                decoded.dimension(), entry.createdMillis, entry.actor,
                ClipboardStore.DATA_VERSION, mods, versions, blobs);
    }

    private Index readIndex(Path dir) throws IOException {
        Path indexFile = dir.resolve(INDEX_FILE);
        if (!Files.isRegularFile(indexFile)) {
            return new Index();
        }
        String json = Files.readString(indexFile, StandardCharsets.UTF_8);
        Index parsed = GSON.fromJson(json, Index.class);
        if (parsed == null || parsed.entries == null) {
            throw new IOException("corrupt blueprint index: " + indexFile);
        }
        return parsed;
    }

    private void writeIndex(Path dir, Index index) throws IOException {
        Path indexFile = dir.resolve(INDEX_FILE);
        Path tmp = dir.resolve(INDEX_FILE + ".tmp");
        Files.writeString(tmp, GSON.toJson(index), StandardCharsets.UTF_8);
        Files.move(tmp, indexFile, StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * A generated storage name (§20.7 :1789-1790): random, collision-checked
     * — user names NEVER build paths.
     */
    private String freshStorageName(Path dir) {
        for (;;) {
            String candidate = "bp-" + UUID.randomUUID().toString().replace("-", "");
            if (!Files.exists(dir.resolve(candidate + EXTENSION))) {
                return candidate;
            }
        }
    }
}
