package com.aomarai.delta.server;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.Patch;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * The upload artifact envelope (#136, §20.6): a format-tagged, bounded,
 * gzip-compressed transport wrapper around the §20.3 canonical patch
 * serialization plus its §20.7 metadata (origin, dimension, data version).
 *
 * <p>Wire layout (big-endian; every declared length is bounds-checked
 * BEFORE any allocation — §hard rule 4):
 *
 * <pre>
 * [int magic 0x444C4331 "DLC1"]
 * [int formatTag]
 * [int dataVersion]
 * [int originX] [int originY] [int originZ]
 * [int dimensionLen] [dimensionLen bytes UTF-8]
 * [int compressedLen] [compressedLen bytes gzip of Patch.serialize()]
 * --- dataVersion >= 2 (#137) ---
 * [int beCount]
 *   beCount × [int x] [int y] [int z] [int nbtLen] [nbtLen bytes NBT]
 * [int versionCount]
 *   versionCount × [int len] [len bytes UTF-8]
 * </pre>
 *
 * <p>The v2 trailer carries the §20.7 block-entity blobs (origin-relative
 * coordinates, NBT bytes as written by {@code saveWithFullMetadata} —
 * materialization is a server-side concern, so this class stays MC-free)
 * and the referenced-mod versions parallel to {@link
 * #referencedModsOf}. A v1 envelope (dataVersion 1) decodes with empty
 * trailer lists — the documented upgrade path.
 *
 * <p>Decoding is hostile-input-hardened (§20.7 :1787-1790): the decompressor
 * byte-counts against the caller's cap and aborts with typed
 * {@link ErrorCode#E_TOO_LARGE} on a compression bomb; {@link Patch#parse}
 * then enforces the §20.3 body limits on the decompressed bytes; truncation
 * and corruption reject as {@link ErrorCode#E_MALFORMED}.
 *
 * <p>Format tags (§20.7 :1783-1786): {@link #FORMAT_INTERNAL} is the only
 * implemented tag today; {@link #FORMAT_SPONGE_V1} and
 * {@link #FORMAT_STRUCTURE_V1} are reserved for the #137 adapters. An
 * unknown tag is a typed {@link ErrorCode#E_MALFORMED} rejection.
 *
 * <p>Pure Java IO over core types — no Minecraft imports, so the codec is
 * unit-testable without a game (§hard rule 2) and safe to drive from the
 * dev harness.
 */
public final class ClipboardArtifact {

    /** Magic prefix {@code "DLC1"} (Delta Clipboard, v1): a wrong magic is corruption. */
    static final int MAGIC = 0x444C4331;

    /** The internal clipboard format (#135/#136): a §20.3 patch in a gzip envelope. */
    public static final int FORMAT_INTERNAL = 1;

    /** RESERVED (#137, §20.7): a Sponge v1 schematic adapter. */
    public static final int FORMAT_SPONGE_V1 = 2;

    /** RESERVED (#137, §20.7): a game-native structure-file adapter. */
    public static final int FORMAT_STRUCTURE_V1 = 3;

    /** Dimension strings are informational metadata; 256 bytes bounds the field. */
    static final int MAX_DIMENSION_BYTES = 256;

    /**
     * One block-entity blob with its ORIGIN-RELATIVE coordinates and its
     * raw NBT bytes (v2 trailer, #137). {@code nbt} is bounded by the
     * caller's blob cap at decode; parsing it is the materializer's job
     * (§20.7 hostile limits).
     */
    public record BlockEntityEntry(int x, int y, int z, byte[] nbt) {}

    /**
     * A decoded envelope: the §20.3 patch plus its §20.7 metadata. The
     * trailer lists are empty for a v1 envelope (the upgrade path).
     */
    public record Decoded(
            int formatTag,
            int dataVersion,
            int originX,
            int originY,
            int originZ,
            String dimension,
            Patch patch,
            List<BlockEntityEntry> blockEntities,
            List<String> referencedModVersions) {}

    /** True when {@code formatTag} names a format this build implements. */
    public static boolean isKnownFormat(int formatTag) {
        return formatTag == FORMAT_INTERNAL;
    }

    /**
     * §20.7 referenced mods: distinct non-minecraft namespaces of a
     * descriptor table, sorted. One source of truth for the #135 capture
     * path and the #136 upload path; versions ride with #137 persistence.
     *
     * <p>Kept here (pure core types, no Minecraft statics) so unit tests
     * can call it without a game bootstrap — {@code ClipboardCapture}
     * holds an eagerly-initialized MC constant that would explode.
     */
    public static List<String> referencedModsOf(BlockDescriptor[] table) {
        TreeSet<String> namespaces = new TreeSet<>();
        for (BlockDescriptor desc : table) {
            String name = desc.name();
            int colon = name.indexOf(':');
            if (colon > 0 && !"minecraft".equals(name.substring(0, colon))) {
                namespaces.add(name.substring(0, colon));
            }
        }
        return List.copyOf(namespaces);
    }

    private ClipboardArtifact() {}

    /**
     * v1-compatible encode: no block entities, no mod versions (the trailer
     * is written only for {@code dataVersion >= 2}).
     */
    public static byte[] encode(int formatTag, int dataVersion, int originX, int originY,
            int originZ, String dimension, Patch patch) {
        return encode(formatTag, dataVersion, originX, originY, originZ, dimension, patch,
                List.of(), List.of());
    }

    /**
     * Encodes an artifact envelope. The gzip stream writes to memory, so the
     * only failure mode is an {@link IOException} from the underlying
     * byte-array stream — reported as typed {@link ErrorCode#E_INTERNAL}
     * (§22.6), never as a raw crash.
     *
     * @param blockEntities the v2 trailer's blob entries (origin-relative
     *     coordinates); ignored for {@code dataVersion < 2}
     * @param referencedModVersions the §20.7 mod-version list parallel to
     *     {@link #referencedModsOf}; ignored for {@code dataVersion < 2}
     * @throws DeltaException E_INTERNAL if the in-memory gzip stream fails
     */
    public static byte[] encode(int formatTag, int dataVersion, int originX, int originY,
            int originZ, String dimension, Patch patch, List<BlockEntityEntry> blockEntities,
            List<String> referencedModVersions) {
        byte[] dimensionBytes = dimension.getBytes(StandardCharsets.UTF_8);
        byte[] patchBytes = patch.serialize();
        try {
            ByteArrayOutputStream compressed = new ByteArrayOutputStream(patchBytes.length);
            try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
                gzip.write(patchBytes);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(compressed.size() + 64);
            DataOutputStream data = new DataOutputStream(out);
            data.writeInt(MAGIC);
            data.writeInt(formatTag);
            data.writeInt(dataVersion);
            data.writeInt(originX);
            data.writeInt(originY);
            data.writeInt(originZ);
            data.writeInt(dimensionBytes.length);
            data.write(dimensionBytes);
            byte[] gz = compressed.toByteArray();
            data.writeInt(gz.length);
            data.write(gz);
            if (dataVersion >= 2) {
                data.writeInt(blockEntities.size());
                for (BlockEntityEntry entry : blockEntities) {
                    data.writeInt(entry.x());
                    data.writeInt(entry.y());
                    data.writeInt(entry.z());
                    data.writeInt(entry.nbt().length);
                    data.write(entry.nbt());
                }
                data.writeInt(referencedModVersions.size());
                for (String version : referencedModVersions) {
                    byte[] versionBytes = version.getBytes(StandardCharsets.UTF_8);
                    data.writeInt(versionBytes.length);
                    data.write(versionBytes);
                }
            }
            data.flush();
            return out.toByteArray();
        } catch (IOException e) {
            throw new DeltaException(ErrorCode.E_INTERNAL, "artifact encode failed: " + e);
        }
    }

    /** Default blob cap (1 MiB) for cap-free callers; production reads config. */
    static final int DEFAULT_MAX_BLOB_BYTES = 1024 * 1024;

    /** Default entry cap (4096) for cap-free callers; production reads config. */
    static final int DEFAULT_MAX_BLOCK_ENTITIES = 4096;

    /** §20.7 mod-version list bound — distinct namespaces are far fewer. */
    static final int MAX_VERSIONS = 4096;

    /**
     * Decodes an artifact envelope with the default hostile caps.
     */
    public static Decoded decode(byte[] envelope, long maxDecompressedBytes) {
        return decode(envelope, maxDecompressedBytes, DEFAULT_MAX_BLOCK_ENTITIES,
                DEFAULT_MAX_BLOB_BYTES);
    }

    /**
     * Decodes an artifact envelope from the fully received buffer.
     *
     * @param envelope the exact bytes the transfer received (its length is
     *        the bound for every field)
     * @param maxDecompressedBytes the §20.7 compression-bomb cap; the
     *        decompressor aborts over it BEFORE allocating more
     * @param maxBlockEntities the v2 trailer's entry-count cap (§20.7
     *        entity-count limit, :1787-1790)
     * @param maxBlobBytes the v2 trailer's TOTAL blob-byte cap (per-entry
     *        lengths are bounded by the same value)
     * @throws DeltaException E_MALFORMED on bad magic, truncation, an
     *         out-of-range length, a corrupt gzip stream or an unknown
     *         format tag; E_TOO_LARGE on a decompression bomb or a v2
     *         trailer over its caps; whatever typed error {@link
     *         Patch#parse} reports for the body
     */
    public static Decoded decode(byte[] envelope, long maxDecompressedBytes,
            int maxBlockEntities, long maxBlobBytes) {
        try {
            DataInputStream data = new DataInputStream(new ByteArrayInputStream(envelope));
            if (data.readInt() != MAGIC) {
                throw new DeltaException(ErrorCode.E_MALFORMED, "artifact magic mismatch");
            }
            int formatTag = data.readInt();
            if (!isKnownFormat(formatTag)) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "unknown artifact format tag " + formatTag);
            }
            int dataVersion = data.readInt();
            int originX = data.readInt();
            int originY = data.readInt();
            int originZ = data.readInt();
            int dimensionLen = data.readInt();
            if (dimensionLen < 0 || dimensionLen > MAX_DIMENSION_BYTES) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "artifact dimension length " + dimensionLen + " out of range");
            }
            byte[] dimensionBytes = new byte[dimensionLen];
            data.readFully(dimensionBytes);
            int compressedLen = data.readInt();
            if (compressedLen < 0 || compressedLen > data.available()) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "artifact compressed length " + compressedLen + " exceeds the envelope");
            }
            byte[] compressed = new byte[compressedLen];
            data.readFully(compressed);
            byte[] patchBytes = inflateBounded(compressed, maxDecompressedBytes);
            Patch patch = Patch.parse(patchBytes);
            String dimension = new String(dimensionBytes, StandardCharsets.UTF_8);
            if (dataVersion < 2) {
                // v1 upgrade path (#137): no trailer — empty lists.
                return new Decoded(formatTag, dataVersion, originX, originY, originZ,
                        dimension, patch, List.of(), List.of());
            }
            int beCount = data.readInt();
            if (beCount < 0 || beCount > maxBlockEntities) {
                throw new DeltaException(ErrorCode.E_TOO_LARGE,
                        "artifact block-entity count " + beCount + " over cap " + maxBlockEntities);
            }
            List<BlockEntityEntry> entries = new ArrayList<>(beCount);
            long totalBlobBytes = 0L;
            for (int i = 0; i < beCount; i++) {
                int x = data.readInt();
                int y = data.readInt();
                int z = data.readInt();
                int nbtLen = data.readInt();
                if (nbtLen < 0 || nbtLen > maxBlobBytes) {
                    throw new DeltaException(ErrorCode.E_TOO_LARGE,
                            "artifact block-entity blob length " + nbtLen + " over cap "
                                    + maxBlobBytes);
                }
                totalBlobBytes += nbtLen;
                if (totalBlobBytes > maxBlobBytes) {
                    throw new DeltaException(ErrorCode.E_TOO_LARGE,
                            "artifact block-entity total exceeds cap " + maxBlobBytes);
                }
                if (nbtLen > data.available()) {
                    throw new DeltaException(ErrorCode.E_MALFORMED,
                            "artifact block-entity blob truncated at entry " + i);
                }
                byte[] nbt = new byte[nbtLen];
                data.readFully(nbt);
                entries.add(new BlockEntityEntry(x, y, z, nbt));
            }
            int versionCount = data.readInt();
            if (versionCount < 0 || versionCount > MAX_VERSIONS) {
                throw new DeltaException(ErrorCode.E_TOO_LARGE,
                        "artifact mod-version count " + versionCount + " over cap "
                                + MAX_VERSIONS);
            }
            List<String> versions = new ArrayList<>(versionCount);
            for (int i = 0; i < versionCount; i++) {
                int len = data.readInt();
                if (len < 0 || len > MAX_DIMENSION_BYTES) {
                    throw new DeltaException(ErrorCode.E_MALFORMED,
                            "artifact mod-version length " + len + " out of range");
                }
                if (len > data.available()) {
                    throw new DeltaException(ErrorCode.E_MALFORMED,
                            "artifact mod-version truncated at entry " + i);
                }
                byte[] versionBytes = new byte[len];
                data.readFully(versionBytes);
                versions.add(new String(versionBytes, StandardCharsets.UTF_8));
            }
            return new Decoded(formatTag, dataVersion, originX, originY, originZ,
                    dimension, patch, List.copyOf(entries), List.copyOf(versions));
        } catch (IOException e) {
            // EOF on a truncated field, a corrupt gzip stream, or anything
            // else the hostile bytes produce: typed rejection (§22.6).
            throw new DeltaException(ErrorCode.E_MALFORMED, "artifact decode failed: " + e);
        }
    }

    /**
     * Gzip-inflates with a byte count enforced BEFORE the buffer grows: a
     * bomb cannot make the server allocate past the cap (§20.7 :1787-1790).
     */
    private static byte[] inflateBounded(byte[] compressed, long maxDecompressedBytes)
            throws IOException {
        // Grow from a modest initial size; the cap check below is the bound.
        ByteArrayOutputStream out = new ByteArrayOutputStream(16 * 1024);
        byte[] scratch = new byte[8192];
        long total = 0L;
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            int read;
            while ((read = gzip.read(scratch)) != -1) {
                total += read;
                if (total > maxDecompressedBytes) {
                    throw new DeltaException(ErrorCode.E_TOO_LARGE,
                            "artifact decompressed size exceeds cap " + maxDecompressedBytes);
                }
                out.write(scratch, 0, read);
            }
        }
        return out.toByteArray();
    }
}
