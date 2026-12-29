package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class DfuTest {

    @Test
    void oldToNewFormat() {
        Map<String, String> old = Map.of("Name", "minecraft:stone", "FACING", "north");
        Dfu.BlockEntry entry = Dfu.fromOldFormat(old);
        assertEquals("minecraft:stone", entry.id());
        assertEquals("north", entry.properties().get("facing"));
        assertEquals(Map.of("Name", "minecraft:stone", "facing", "north"),
                Dfu.toOldFormat(entry));
    }

    @Test
    void paletteTranslation() {
        int[] translated = Dfu.translatePalette(new int[]{0, 2, 1}, new int[]{5, 6, 7});
        assertEquals(java.util.Arrays.toString(new int[]{5, 7, 6}),
                java.util.Arrays.toString(translated));
        assertThrows(IllegalArgumentException.class,
                () -> Dfu.translatePalette(new int[]{9}, new int[]{1}));
    }

    @Test
    void downgradeCompatibility() {
        assertTrue(Dfu.Versions.canDowngrade("1.21.11", "1.20"));
        assertFalse(Dfu.Versions.canDowngrade("1.20", "1.21.11"));
        assertFalse(Dfu.Versions.canDowngrade("1.21.11", "9.9.9"));
    }
}
