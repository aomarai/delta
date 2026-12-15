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
 * </pre>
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

    /** A decoded envelope: the §20.3 patch plus its §20.7 metadata. */
    public record Decoded(
            int formatTag,
            int dataVersion,
            int originX,
            int originY,
            int originZ,
            String dimension,
            Patch patch) {}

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
     * Encodes an artifact envelope. The gzip stream writes to memory, so the
     * only failure mode is an {@link IOException} from the underlying
     * byte-array stream — reported as typed {@link ErrorCode#E_INTERNAL}
     * (§22.6), never as a raw crash.
     *
     * @throws DeltaException E_INTERNAL if the in-memory gzip stream fails
     */
    public static byte[] encode(int formatTag, int dataVersion, int originX, int originY,
            int originZ, String dimension, Patch patch) {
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
            data.flush();
            return out.toByteArray();
        } catch (IOException e) {
            throw new DeltaException(ErrorCode.E_INTERNAL, "artifact encode failed: " + e);
        }
    }

    /**
     * Decodes an artifact envelope from the fully received buffer.
     *
     * @param envelope the exact bytes the transfer received (its length is
     *        the bound for every field)
     * @param maxDecompressedBytes the §20.7 compression-bomb cap; the
     *        decompressor aborts over it BEFORE allocating more
     * @throws DeltaException E_MALFORMED on bad magic, truncation, an
     *         out-of-range length, a corrupt gzip stream or an unknown
     *         format tag; E_TOO_LARGE on a decompression bomb; whatever
     *         typed error {@link Patch#parse} reports for the body
     */
    public static Decoded decode(byte[] envelope, long maxDecompressedBytes) {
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
            return new Decoded(formatTag, dataVersion, originX, originY, originZ,
                    new String(dimensionBytes, StandardCharsets.UTF_8), Patch.parse(patchBytes));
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
