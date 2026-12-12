package com.aomarai.delta.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Decoded {@code C2SOpRequest.parameters} for the fill operation (§20.4,
 * schema version 1): the target block descriptor every cell of the
 * selection is set to.
 *
 * <p>Wire format (integers big-endian, lengths varint):
 * <pre>
 *   int32   schemaVersion   (= {@link #SCHEMA_VERSION})
 *   varint  nameLength      followed by that many UTF-8 bytes (the name)
 *   varint  propertyCount   followed by propertyCount pairs of
 *                           (varint keyLength, key, varint valueLength, value)
 * </pre>
 *
 * <p>No CRC: parameters are transient request bytes, not persisted
 * artifacts — admission plus the schema check cover integrity, and any
 * structural violation rejects with a typed code (§22.6). Decoding is
 * strict {@code atEnd}: trailing bytes are malformed, never ignored. Every
 * declared length is bounds-checked before allocation ({@link FormatIO.Cursor}
 * caps strings at the descriptor limits and throws {@link ErrorCode#E_TOO_LARGE}
 * beyond them — §hard rule 4: bounds before allocation). Decoding rebuilds
 * the descriptor through {@link BlockDescriptor#of}, which re-validates the
 * caps and the canonical (sorted) pair order.
 */
public record FillParameters(BlockDescriptor target) {

    /** Parameter schema version of the fill op (§20.4). */
    public static final int SCHEMA_VERSION = 1;

    public static FillParameters of(BlockDescriptor target) {
        return new FillParameters(target);
    }

    /**
     * Decodes request parameters; any structural violation throws a typed
     * {@link DeltaException} (E_MALFORMED / E_TOO_LARGE) — never a raw
     * index error or a negative allocation.
     */
    public static FillParameters parse(byte[] data) {
        FormatIO.Cursor cursor = new FormatIO.Cursor(data);
        int version = cursor.readInt();
        if (version != SCHEMA_VERSION) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "unsupported fill parameter schema version " + version
                            + " (expected " + SCHEMA_VERSION + ")");
        }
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
        if (!cursor.atEnd()) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "trailing bytes after fill parameters");
        }
        String[] pairs = new String[propertyCount * 2];
        for (int i = 0; i < propertyCount; i++) {
            pairs[2 * i] = keys[i];
            pairs[2 * i + 1] = values[i];
        }
        return new FillParameters(BlockDescriptor.of(name, pairs));
    }

    /** Encodes to wire bytes; deterministic for a given descriptor. */
    public byte[] toBytes() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FormatIO.writeInt(out, SCHEMA_VERSION);
        writeString(out, target.name());
        String[] keys = target.propertyKeys();
        String[] values = target.propertyValues();
        FormatIO.writeVarint(out, keys.length);
        for (int i = 0; i < keys.length; i++) {
            writeString(out, keys[i]);
            writeString(out, values[i]);
        }
        return out.toByteArray();
    }

    private static void writeString(ByteArrayOutputStream out, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        FormatIO.writeVarint(out, bytes.length);
        out.write(bytes, 0, bytes.length);
    }
}
