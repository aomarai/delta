package com.aomarai.delta.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Decoded {@code C2SOpRequest.parameters} for the replace operation
 * (#150, §20.4, schema version 1; §22.2 "From mask, to palette"): the
 * {@code from} mask descriptor — blocks whose current state matches it
 * exactly are replaced — and the {@code to} descriptor they are swapped
 * for.
 *
 * <p>Wire format (integers big-endian, lengths varint) — the fill
 * descriptor encoding applied twice, {@code from} first:
 * <pre>
 *   int32   schemaVersion   (= {@link #SCHEMA_VERSION})
 *   varint  nameLength      followed by that many UTF-8 bytes (the name)
 *   varint  propertyCount   followed by propertyCount pairs of
 *                           (varint keyLength, key, varint valueLength, value)
 *   ... once per descriptor: from, then to ...
 * </pre>
 *
 * <p>No CRC: parameters are transient request bytes, not persisted
 * artifacts — admission plus the schema check cover integrity, and any
 * structural violation rejects with a typed code (§22.6). Decoding is
 * strict {@code atEnd}: trailing bytes are malformed, never ignored. Every
 * declared length is bounds-checked before allocation ({@link FormatIO.Cursor}
 * caps strings at the descriptor limits and throws {@link ErrorCode#E_TOO_LARGE}
 * beyond them — §hard rule 4: bounds before allocation). Decoding rebuilds
 * each descriptor through {@link BlockDescriptor#of}, which re-validates the
 * caps and the canonical (sorted) pair order.
 */
public record ReplaceParameters(BlockDescriptor from, BlockDescriptor to) {

    /** Parameter schema version of the replace op (§20.4). */
    public static final int SCHEMA_VERSION = 1;

    public static ReplaceParameters of(BlockDescriptor from, BlockDescriptor to) {
        return new ReplaceParameters(from, to);
    }

    /**
     * Decodes request parameters; any structural violation throws a typed
     * {@link DeltaException} (E_MALFORMED / E_TOO_LARGE) — never a raw
     * index error or a negative allocation.
     */
    public static ReplaceParameters parse(byte[] data) {
        FormatIO.Cursor cursor = new FormatIO.Cursor(data);
        int version = cursor.readInt();
        if (version != SCHEMA_VERSION) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "unsupported replace parameter schema version " + version
                            + " (expected " + SCHEMA_VERSION + ")");
        }
        BlockDescriptor from = readDescriptor(cursor);
        BlockDescriptor to = readDescriptor(cursor);
        if (!cursor.atEnd()) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "trailing bytes after replace parameters");
        }
        return new ReplaceParameters(from, to);
    }

    /** Encodes to wire bytes; deterministic for a given descriptor pair. */
    public byte[] toBytes() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FormatIO.writeInt(out, SCHEMA_VERSION);
        writeDescriptor(out, from);
        writeDescriptor(out, to);
        return out.toByteArray();
    }

    private static BlockDescriptor readDescriptor(FormatIO.Cursor cursor) {
        String name = cursor.readString(BlockDescriptor.MAX_NAME_BYTES);
        int propertyCount = cursor.readVarint();
        if (propertyCount < 0) {
            // readVarint already rejects overflow at the source (#81); this
            // guard stays as defense-in-depth at the hostile boundary —
            // reject before the array allocation below.
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "negative property count: " + propertyCount);
        }
        if (propertyCount > BlockDescriptor.MAX_PROPERTIES) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "declared property count exceeds cap: " + propertyCount);
        }
        String[] keys = new String[propertyCount];
        String[] values = new String[propertyCount];
        for (int i = 0; i < propertyCount; i++) {
            keys[i] = cursor.readString(BlockDescriptor.MAX_PROPERTY_BYTES);
            values[i] = cursor.readString(BlockDescriptor.MAX_PROPERTY_BYTES);
        }
        String[] pairs = new String[propertyCount * 2];
        for (int i = 0; i < propertyCount; i++) {
            pairs[2 * i] = keys[i];
            pairs[2 * i + 1] = values[i];
        }
        return BlockDescriptor.of(name, pairs);
    }

    private static void writeDescriptor(ByteArrayOutputStream out,
            BlockDescriptor descriptor) {
        writeString(out, descriptor.name());
        String[] keys = descriptor.propertyKeys();
        String[] values = descriptor.propertyValues();
        FormatIO.writeVarint(out, keys.length);
        for (int i = 0; i < keys.length; i++) {
            writeString(out, keys[i]);
            writeString(out, values[i]);
        }
    }

    private static void writeString(ByteArrayOutputStream out, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        FormatIO.writeVarint(out, bytes.length);
        out.write(bytes, 0, bytes.length);
    }
}
