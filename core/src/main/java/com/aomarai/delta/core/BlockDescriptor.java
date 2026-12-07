package com.aomarai.delta.core;

import java.util.Arrays;
import org.jspecify.annotations.NullMarked;

/**
 * Stable identity of a block state (§20.2): a registry name plus its
 * properties as sorted key-value pairs (resource-location strings; runtime
 * numeric ids are never stored). Immutable value type; equality is
 * structural over name and the sorted property pairs.
 *
 * <p>Canonical construction sorts pairs by property key, so two descriptors
 * built from the same pairs in any order are equal and serialize identically
 * (§21.9: no unordered iteration when order affects results).
 */
@NullMarked
public final class BlockDescriptor {

    /** Maximum registry-name length in UTF-8 bytes (§20.1: resource locations). */
    public static final int MAX_NAME_BYTES = 256;

    /** Maximum property pairs per descriptor (a block state carries a few). */
    public static final int MAX_PROPERTIES = 32;

    /** Maximum length of a single property key or value in UTF-8 bytes. */
    public static final int MAX_PROPERTY_BYTES = 64;

    private final String name;
    private final String[] propertyKeys;
    private final String[] propertyValues;

    private BlockDescriptor(String name, String[] propertyKeys, String[] propertyValues) {
        this.name = name;
        this.propertyKeys = propertyKeys;
        this.propertyValues = propertyValues;
    }

    /**
     * Builds a canonical descriptor from alternating property-key/value pairs.
     *
     * @throws DeltaException E_TOO_LARGE if any length cap is exceeded (checked
     *     before allocation)
     */
    public static BlockDescriptor of(String name, String... keyValuePairs) {
        int nameBytes = utf8Length(name);
        if (nameBytes > MAX_NAME_BYTES) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "descriptor name exceeds " + MAX_NAME_BYTES + " bytes: " + nameBytes);
        }
        if (keyValuePairs.length % 2 != 0) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "descriptor properties must be key-value pairs, got " + keyValuePairs.length);
        }
        int propertyCount = keyValuePairs.length / 2;
        if (propertyCount > MAX_PROPERTIES) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "descriptor properties exceed cap " + MAX_PROPERTIES + ": " + propertyCount);
        }
        for (int i = 0; i < keyValuePairs.length; i++) {
            int bytes = utf8Length(keyValuePairs[i]);
            if (bytes > MAX_PROPERTY_BYTES) {
                throw new DeltaException(ErrorCode.E_TOO_LARGE,
                        "descriptor property exceeds " + MAX_PROPERTY_BYTES + " bytes: " + bytes);
            }
        }
        // Sort pairs by key (stable index-based sort keeps duplicates ordered).
        Integer[] order = new Integer[propertyCount];
        for (int i = 0; i < propertyCount; i++) {
            order[i] = i;
        }
        final String[] keysSnapshot = keyValuePairs;
        Arrays.sort(order, (a, b) -> keysSnapshot[2 * a].compareTo(keysSnapshot[2 * b]));
        String[] keys = new String[propertyCount];
        String[] values = new String[propertyCount];
        for (int i = 0; i < propertyCount; i++) {
            keys[i] = keyValuePairs[2 * order[i]];
            values[i] = keyValuePairs[2 * order[i] + 1];
        }
        return new BlockDescriptor(name, keys, values);
    }

    /** The registry name (resource-location string). */
    public String name() {
        return name;
    }

    /** Property keys, sorted; length equals {@link #propertyCount()}. */
    public String[] propertyKeys() {
        return propertyKeys.clone();
    }

    /** Property values aligned with {@link #propertyKeys()}. */
    public String[] propertyValues() {
        return propertyValues.clone();
    }

    // Package-private accessors for serialization: no defensive clones in
    // the write loop (arrays are never handed out or mutated).
    String[] rawPropertyKeys() {
        return propertyKeys;
    }

    String[] rawPropertyValues() {
        return propertyValues;
    }

    public int propertyCount() {
        return propertyKeys.length;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof BlockDescriptor)) {
            return false;
        }
        BlockDescriptor o = (BlockDescriptor) other;
        return name.equals(o.name)
                && Arrays.equals(propertyKeys, o.propertyKeys)
                && Arrays.equals(propertyValues, o.propertyValues);
    }

    @Override
    public int hashCode() {
        int result = name.hashCode();
        for (int i = 0; i < propertyKeys.length; i++) {
            result = 31 * result + propertyKeys[i].hashCode();
            result = 31 * result + propertyValues[i].hashCode();
        }
        return result;
    }

    static int utf8Length(String s) {
        int bytes = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x80) {
                bytes += 1;
            } else if (c < 0x800) {
                bytes += 2;
            } else {
                // Surrogates and supplementary chars count 3 bytes each; a
                // surrogate pair sums consistently across the two chars.
                bytes += 3;
            }
        }
        return bytes;
    }
}
