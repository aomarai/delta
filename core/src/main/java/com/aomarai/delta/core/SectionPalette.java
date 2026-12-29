package com.aomarai.delta.core;

import java.util.Arrays;
import org.jspecify.annotations.NullMarked;

/**
 * Palette strategy choice for a 16×16×16 section, mirroring the vanilla
 * palette families without importing game types: {@link Strategy#LINEAR}
 * for small local palettes, {@link Strategy#HASHMAP} when the local
 * palette grows past 256 entries, {@link Strategy#GLOBAL} when every
 * entry is a registry-global id (no local palette needed). Pure model —
 * the adapter layer maps these choices onto {@code LinearPalette}/
 * {@code HashMapPalette}/{@code GlobalPalette} at apply time.
 */
@NullMarked
public final class SectionPalette {

    public enum Strategy {
        LINEAR,
        HASHMAP,
        GLOBAL
    }

    /** Local palettes above this entry count use a hash map (vanilla threshold). */
    public static final int LINEAR_MAX_ENTRIES = 256;

    /** Section volume: 16×16×16. */
    public static final int SECTION_VOLUME = 4096;

    private SectionPalette() {}

    /**
     * Choose a strategy for a section described by {@code stateIds}.
     * {@code globalIds} marks sections whose entries are all registry
     * globals (the adapter passes ids already resolved to globals).
     */
    public static Strategy choose(int[] stateIds, boolean globalIds) {
        if (globalIds) {
            return Strategy.GLOBAL;
        }
        int unique = countUnique(stateIds);
        return unique > LINEAR_MAX_ENTRIES ? Strategy.HASHMAP : Strategy.LINEAR;
    }

    /** Bits per entry for a palette of {@code paletteSize} entries (0 for a single entry). */
    public static int bitsPerEntry(int paletteSize) {
        if (paletteSize <= 1) {
            return 0;
        }
        return 32 - Integer.numberOfLeadingZeros(paletteSize - 1);
    }

    /** Number of distinct values in {@code values} (sorted-scan, no allocation beyond a copy). */
    public static int countUnique(int[] values) {
        int[] sorted = Arrays.copyOf(values, values.length);
        Arrays.sort(sorted);
        int unique = 0;
        int prev = 0;
        for (int i = 0; i < sorted.length; i++) {
            if (i == 0 || sorted[i] != prev) {
                unique++;
            }
            prev = sorted[i];
        }
        return unique;
    }
}
