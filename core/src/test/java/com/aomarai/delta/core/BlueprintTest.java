package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

class BlueprintTest {

    @Test
    void encodeDecodeRoundTrip() {
        List<Blueprint.PaletteEntry> palette = List.of(
                new Blueprint.PaletteEntry("minecraft:stone", new byte[0]),
                new Blueprint.PaletteEntry("minecraft:chest", new byte[]{1, 2, 3}));
        List<int[]> positions = List.of(new int[]{0, 0, 0}, new int[]{1, 2, 3});
        byte[] encoded = Blueprint.encode("test", palette, positions,
                List.of("minecraft:pig"));
        Blueprint.Data decoded = Blueprint.decode(encoded);
        assertEquals(2, decoded.palette().size());
        assertEquals("minecraft:chest", decoded.palette().get(1).blockId());
        assertEquals(2, decoded.positions().size());
        assertEquals(List.of("minecraft:pig"), decoded.entityIds());
    }

    @Test
    void badMagicRejected() {
        assertThrows(IllegalArgumentException.class, () -> Blueprint.decode(new byte[]{0, 0, 0, 1}));
    }

    @Test
    void stampTransforms() {
        assertArrayEquals(new int[]{-2, 0, 1}, Blueprint.Stamp.rotate(new int[]{1, 0, 2}, 1));
        assertArrayEquals(new int[]{-1, 0, 2}, Blueprint.Stamp.flip(new int[]{1, 0, 2}, 0));
        assertArrayEquals(new int[]{2, 4, 6}, Blueprint.Stamp.scale(new int[]{1, 2, 3}, 2.0));
    }

    private static void assertArrayEquals(int[] expected, int[] actual) {
        assertEquals(java.util.Arrays.toString(expected), java.util.Arrays.toString(actual));
    }
}
