package com.aomarai.delta.client.ui.palette;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Canonicalization contract of {@link PaletteEntry} (§32.7 palette row):
 * id/name validation, null-tag handling, defensive unmodifiable tag copy.
 */
class PaletteEntryTest {

    private static PaletteEntry entry(String id, String name, String... tags) {
        return new PaletteEntry(id, name, List.of(tags));
    }

    @Test
    void accessorsRoundTrip() {
        final PaletteEntry e = entry("minecraft:stone", "Stone", "#minecraft:stone_ore_rates");
        assertEquals("minecraft:stone", e.id());
        assertEquals("Stone", e.name());
        assertEquals(List.of("#minecraft:stone_ore_rates"), e.tags());
    }

    @Test
    void nullOrEmptyIdRejected() {
        assertThrows(IllegalArgumentException.class, () -> new PaletteEntry(null, "Stone", List.of()));
        assertThrows(IllegalArgumentException.class, () -> new PaletteEntry("", "Stone", List.of()));
    }

    @Test
    void nullOrEmptyNameRejected() {
        assertThrows(IllegalArgumentException.class, () -> new PaletteEntry("minecraft:stone", null, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new PaletteEntry("minecraft:stone", "", List.of()));
    }

    @Test
    void nullTagsTreatedAsEmpty() {
        final PaletteEntry e = new PaletteEntry("minecraft:stone", "Stone", null);
        assertTrue(e.tags().isEmpty());
    }

    @Test
    void nullTagElementRejected() {
        final List<String> tags = new ArrayList<>();
        tags.add("#minecraft:rails");
        tags.add(null);
        assertThrows(IllegalArgumentException.class,
                () -> new PaletteEntry("minecraft:rail", "Rail", tags));
    }

    @Test
    void tagsCopiedDefensivelyAndUnmodifiable() {
        final List<String> tags = new ArrayList<>();
        tags.add("#minecraft:rails");
        final PaletteEntry e = new PaletteEntry("minecraft:rail", "Rail", tags);
        tags.add("#minecraft:mutated");
        assertEquals(List.of("#minecraft:rails"), e.tags());
        assertThrows(UnsupportedOperationException.class, () -> e.tags().add("#x"));
    }
}
