package com.aomarai.delta.core;

import java.util.Map;
import org.jspecify.annotations.NullMarked;

/**
 * Cross-version data (M14, #248): DFU translation — old
 * {@code Name}/{@code Properties} block entries map to new
 * {@code id}/{@code properties}; palette-strategy translation
 * re-indexes palette entries between formats. A version list
 * plus compatibility table drives downgrades.
 */
@NullMarked
public final class Dfu {

    /** A block entry in either format. */
    public record BlockEntry(String id, Map<String, String> properties) {}

    /**
     * Translate an old-format entry (Name/Properties) to the new
     * format (id/properties). The {@code Name} value becomes the
     * id; property keys are lowercased.
     */
    public static BlockEntry fromOldFormat(Map<String, String> old) {
        String name = old.get("Name");
        if (name == null) {
            throw new IllegalArgumentException("missing Name in old-format entry");
        }
        Map<String, String> properties = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, String> entry : old.entrySet()) {
            if (!entry.getKey().equals("Name")) {
                properties.put(entry.getKey().toLowerCase(java.util.Locale.ROOT),
                        entry.getValue());
            }
        }
        return new BlockEntry(name, java.util.Map.copyOf(properties));
    }

    /** Translate a new-format entry back to old Name/Properties. */
    public static Map<String, String> toOldFormat(BlockEntry entry) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        out.put("Name", entry.id());
        for (Map.Entry<String, String> property : entry.properties().entrySet()) {
            out.put(property.getKey(), property.getValue());
        }
        return out;
    }

    /**
     * Palette-strategy translation: re-index a palette by the
     * given id mapping (old palette index → new palette index).
     */
    public static int[] translatePalette(int[] indices, int[] oldToNew) {
        int[] out = new int[indices.length];
        for (int i = 0; i < indices.length; i++) {
            int oldIndex = indices[i];
            if (oldIndex < 0 || oldIndex >= oldToNew.length) {
                throw new IllegalArgumentException("palette index out of range: " + oldIndex);
            }
            out[i] = oldToNew[oldIndex];
        }
        return out;
    }

    /** Known data versions and downgrade compatibility. */
    public static final class Versions {
        private Versions() {}

        /** Data versions, newest first. */
        public static final String[] VERSIONS = {
                "1.21.11", "1.21.10", "1.21.9", "1.21.8", "1.21.7", "1.21.6",
                "1.21.5", "1.21.4", "1.21.3", "1.21.2", "1.21.1", "1.21",
                "1.20.6", "1.20.5", "1.20.4", "1.20.3", "1.20.2", "1.20.1",
                "1.20", "1.19.4", "1.19.3", "1.19.2", "1.19.1", "1.19",
                "1.18.2", "1.18.1", "1.18", "1.17.1", "1.17", "1.16.5",
                "1.16.4", "1.16.3", "1.16.2", "1.16.1", "1.16", "1.15.2",
                "1.15.1", "1.15", "1.14.4", "1.14.3", "1.14.2", "1.14.1",
                "1.14", "1.13.2", "1.13.1", "1.13", "1.12.2", "1.12.1",
                "1.12", "1.11.2", "1.11.1", "1.11", "1.10.2", "1.10.1",
                "1.10", "1.9.4", "1.9.3", "1.9.2", "1.9.1", "1.9", "1.8.9",
                "1.8.8", "1.8.7", "1.8.6", "1.8.5", "1.8.4", "1.8.3",
                "1.8.2", "1.8.1", "1.8", "1.7.10", "1.7.9", "1.7.8",
                "1.7.7", "1.7.6", "1.7.5", "1.7.4", "1.7.3", "1.7.2",
                "1.7.1", "1.7", "1.6.4", "1.6.2", "1.6.1", "1.6", "1.5.2",
                "1.5.1", "1.5", "1.4.7", "1.4.6", "1.4.5", "1.4.4",
                "1.4.3", "1.4.2", "1.4.1", "1.4", "1.3.2", "1.3.1", "1.3",
                "1.2.5", "1.2.4", "1.2.3", "1.2.2", "1.2.1", "1.2", "1.1",
                "1.0.0", "1.0"
        };

        /** Whether {@code from} can be downgraded to {@code to}. */
        public static boolean canDowngrade(String from, String to) {
            int fromIndex = indexOf(from);
            int toIndex = indexOf(to);
            return fromIndex >= 0 && toIndex >= 0 && fromIndex < toIndex;
        }

        private static int indexOf(String version) {
            for (int i = 0; i < VERSIONS.length; i++) {
                if (VERSIONS[i].equals(version)) {
                    return i;
                }
            }
            return -1;
        }
    }
}
