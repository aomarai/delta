package com.aomarai.delta.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.zip.CRC32;
import org.jspecify.annotations.NullMarked;

/**
 * Session palette (§20.2): maps block state descriptors to small integer
 * indices. Index order is insertion order — the palette is an array, so
 * iteration and serialization are deterministic (§21.9: never iterate
 * unordered collections when order affects results). Runtime state ids can be
 * bound to indices for the session but are <b>never serialized</b> (§20.1:
 * registry names, not runtime ids).
 *
 * <p>Serialized form (§20.1): magic, format version, entry count, then each
 * descriptor length-prefixed, with a CRC32 footer. Unknown magic, a newer
 * format version, corrupted bytes and cap violations are rejected with typed
 * errors; declared sizes are always checked against hard limits and the
 * remaining input before allocation.
 *
 * <p>Mutable during palette construction; callers must not share an instance
 * across threads while mutating (AGENTS.md: builders confined to creating
 * code).
 */
@NullMarked
public final class BlockPalette {

    /** Magic for the palette format: 'D','L','T','P' (Delta palette). */
    static final int MAGIC = 0x444C5450;

    /** Current palette format version. */
    static final int FORMAT_VERSION = 1;

    /** Maximum entries per palette (§20.12: descriptors per patch, 65,536). */
    public static final int MAX_ENTRIES = 65_536;

    private final List<BlockDescriptor> entries;
    private final HashMap<BlockDescriptor, Integer> indexByDescriptor;

    // Session-local runtime state id bindings; open addressing, int-only,
    // never iterated (lookup only) so unordered storage cannot leak into
    // results. Not serialized.
    private int[] stateIdKeys;
    private int[] stateIdValues;
    private int stateIdCapacity;
    private int stateIdCount;

    public BlockPalette() {
        entries = new ArrayList<>();
        indexByDescriptor = new HashMap<>();
        stateIdCapacity = 16;
        stateIdKeys = new int[stateIdCapacity];
        stateIdValues = new int[stateIdCapacity];
        Arrays.fill(stateIdKeys, -1);
    }

    /** Number of assigned indices. */
    public int size() {
        return entries.size();
    }

    /** Index of a descriptor, or -1 when absent. Does not allocate. */
    public int indexOf(BlockDescriptor descriptor) {
        Integer found = indexByDescriptor.get(descriptor);
        return found == null ? -1 : found;
    }

    /**
     * Returns the index for a descriptor, assigning the next index if absent.
     *
     * @throws DeltaException E_TOO_LARGE when the palette is at MAX_ENTRIES
     *     (checked before growing)
     */
    public int assign(BlockDescriptor descriptor) {
        Integer found = indexByDescriptor.get(descriptor);
        if (found != null) {
            return found;
        }
        if (entries.size() >= MAX_ENTRIES) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "palette exceeds cap " + MAX_ENTRIES);
        }
        int index = entries.size();
        entries.add(descriptor);
        indexByDescriptor.put(descriptor, index);
        return index;
    }

    /** Descriptor at an index. */
    public BlockDescriptor descriptorAt(int index) {
        if (index < 0 || index >= entries.size()) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "palette index out of range: " + index);
        }
        return entries.get(index);
    }

    /** Deterministic iteration in index order (insertion order). */
    public Iterable<BlockDescriptor> descriptors() {
        return entries;
    }

    /** Binds a session runtime state id to an index. Not serialized. */
    public void bindStateId(int stateId, int index) {
        int slot = stateIdSlot(stateId);
        while (stateIdKeys[slot] != -1) {
            if (stateIdKeys[slot] == stateId) {
                stateIdValues[slot] = index;
                return;
            }
            slot = (slot + 1) & (stateIdCapacity - 1);
        }
        stateIdKeys[slot] = stateId;
        stateIdValues[slot] = index;
        stateIdCount++;
        if (stateIdCount * 2 >= stateIdCapacity) {
            growStateIdTable();
        }
    }

    /** Index bound to a runtime state id, or -1. */
    public int stateIdToIndex(int stateId) {
        int slot = stateIdSlot(stateId);
        while (stateIdKeys[slot] != -1) {
            if (stateIdKeys[slot] == stateId) {
                return stateIdValues[slot];
            }
            slot = (slot + 1) & (stateIdCapacity - 1);
        }
        return -1;
    }

    private int stateIdSlot(int stateId) {
        int h = stateId * 0x9E3779B1;
        return (h ^ (h >>> 16)) & (stateIdCapacity - 1);
    }

    private void growStateIdTable() {
        int[] oldKeys = stateIdKeys;
        int[] oldValues = stateIdValues;
        stateIdCapacity *= 2;
        stateIdKeys = new int[stateIdCapacity];
        stateIdValues = new int[stateIdCapacity];
        Arrays.fill(stateIdKeys, -1);
        for (int i = 0; i < oldKeys.length; i++) {
            if (oldKeys[i] != -1) {
                int slot = stateIdSlot(oldKeys[i]);
                while (stateIdKeys[slot] != -1) {
                    slot = (slot + 1) & (stateIdCapacity - 1);
                }
                stateIdKeys[slot] = oldKeys[i];
                stateIdValues[slot] = oldValues[i];
            }
        }
    }

    /** Serializes the palette (magic, version, entries, CRC32 footer). */
    public byte[] serialize() {
        ByteArrayOutputStream out = new ByteArrayOutputStream(64 + entries.size() * 16);
        writeInt(out, MAGIC);
        writeInt(out, FORMAT_VERSION);
        writeInt(out, entries.size());
        for (int i = 0; i < entries.size(); i++) {
            BlockDescriptor d = entries.get(i);
            byte[] name = d.name().getBytes(StandardCharsets.UTF_8);
            writeInt(out, name.length);
            out.write(name, 0, name.length);
            writeInt(out, d.propertyCount());
            for (int p = 0; p < d.propertyCount(); p++) {
                byte[] k = d.rawPropertyKeys()[p].getBytes(StandardCharsets.UTF_8);
                byte[] v = d.rawPropertyValues()[p].getBytes(StandardCharsets.UTF_8);
                writeInt(out, k.length);
                out.write(k, 0, k.length);
                writeInt(out, v.length);
                out.write(v, 0, v.length);
            }
        }
        CRC32 crc = new CRC32();
        crc.update(out.toByteArray());
        writeInt(out, (int) crc.getValue());
        return out.toByteArray();
    }

    /**
     * Parses a palette produced by {@link #serialize()}. Hostile input is
     * rejected: declared sizes are checked against hard limits and remaining
     * input before allocation (§20.1).
     *
     * @throws DeltaException E_MALFORMED for bad magic, newer version,
     *     corruption or truncation; E_TOO_LARGE for cap violations
     */
    public static BlockPalette deserialize(byte[] data) {
        Cursor c = new Cursor(data);
        if (c.readInt() != MAGIC) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "unknown palette magic");
        }
        int version = c.readInt();
        if (version > FORMAT_VERSION) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "palette format version " + version + " is newer than supported " + FORMAT_VERSION);
        }
        if (version != FORMAT_VERSION) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "unsupported palette format version " + version);
        }
        int count = c.readInt();
        if (count < 0 || count > MAX_ENTRIES) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "declared palette entries out of range: " + count);
        }
        BlockPalette palette = new BlockPalette();
        for (int i = 0; i < count; i++) {
            String name = c.readString(BlockDescriptor.MAX_NAME_BYTES);
            int propCount = c.readInt();
            if (propCount < 0 || propCount > BlockDescriptor.MAX_PROPERTIES) {
                throw new DeltaException(ErrorCode.E_TOO_LARGE,
                        "declared property count out of range: " + propCount);
            }
            String[] keys = new String[propCount];
            String[] values = new String[propCount];
            for (int p = 0; p < propCount; p++) {
                keys[p] = c.readString(BlockDescriptor.MAX_PROPERTY_BYTES);
                values[p] = c.readString(BlockDescriptor.MAX_PROPERTY_BYTES);
            }
            // Re-canonicalize through the public constructor path so stored
            // order is the sorted order regardless of input order.
            String[] flat = new String[2 * propCount];
            for (int p = 0; p < propCount; p++) {
                flat[2 * p] = keys[p];
                flat[2 * p + 1] = values[p];
            }
            BlockDescriptor d = BlockDescriptor.of(name, flat);
            palette.entries.add(d);
            palette.indexByDescriptor.put(d, i);
        }
        int storedCrc = c.readInt();
        if (!c.atEnd()) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "trailing bytes after palette footer");
        }
        CRC32 crc = new CRC32();
        crc.update(data, 0, data.length - 4);
        if ((int) crc.getValue() != storedCrc) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "palette checksum mismatch");
        }
        return palette;
    }

    private static void writeInt(ByteArrayOutputStream out, int value) {
        out.write(value >>> 24);
        out.write(value >>> 16);
        out.write(value >>> 8);
        out.write(value);
    }

    /** Bounds-checked reader: every declared length is validated before use. */
    private static final class Cursor {
        private final byte[] data;
        private int position;

        Cursor(byte[] data) {
            this.data = data;
        }

        boolean atEnd() {
            return position == data.length;
        }

        int readInt() {
            require(4);
            int value = ((data[position] & 0xFF) << 24)
                    | ((data[position + 1] & 0xFF) << 16)
                    | ((data[position + 2] & 0xFF) << 8)
                    | (data[position + 3] & 0xFF);
            position += 4;
            return value;
        }

        String readString(int maxBytes) {
            int length = readInt();
            if (length < 0) {
                throw new DeltaException(ErrorCode.E_MALFORMED, "negative string length: " + length);
            }
            if (length > maxBytes) {
                throw new DeltaException(ErrorCode.E_TOO_LARGE,
                        "declared string length exceeds cap: " + length);
            }
            if (length > data.length - position) {
                throw new DeltaException(ErrorCode.E_MALFORMED, "string exceeds remaining input");
            }
            String s = new String(data, position, length, StandardCharsets.UTF_8);
            position += length;
            return s;
        }

        private void require(int bytes) {
            if (bytes > data.length - position) {
                throw new DeltaException(ErrorCode.E_MALFORMED, "truncated palette input");
            }
        }
    }

}
