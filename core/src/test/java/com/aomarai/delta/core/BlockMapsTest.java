package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Block maps (#282): families, voxelization, Lab colour computation. */
class BlockMapsTest {

    @Test
    void familyLookupAndConversion() {
        FamilyMap families = new FamilyMap();
        families.register("oak_wood", List.of("oak_log", "oak_planks", "oak_stairs"));
        families.register("birch_wood", List.of("birch_log", "birch_planks", "birch_stairs"));
        assertEquals("oak_wood", families.familyOf("oak_planks"));
        assertEquals("birch_planks", families.convert("oak_planks", "birch_wood"));
        assertNull(families.convert("oak_planks", "oak_wood"));
        assertNull(families.familyOf("unknown:block"));
    }

    @Test
    void voxelMapSamplesSolidCells() {
        HDVoxelMap map = new HDVoxelMap(c -> c[0] < 2);
        assertTrue(map.solid(0, 0, 0));
        assertTrue(map.solid(1, 3, 3));
        assertEquals(0.5, map.solidity(), 1e-9);
        assertEquals(false, map.solid(4, 0, 0));
    }

    @Test
    void labConversionWhiteAndBlack() {
        BlockColourComputation.Lab white = BlockColourComputation.fromRgb(255, 255, 255);
        assertEquals(100.0, white.l(), 0.5);
        assertEquals(0.0, white.a(), 0.5);
        BlockColourComputation.Lab black = BlockColourComputation.fromRgb(0, 0, 0);
        assertEquals(0.0, black.l(), 0.5);
    }

    @Test
    void colourCacheInvalidatesOnPackReload() {
        BlockColourMap map = new BlockColourMap();
        map.put("minecraft:stone", 128, 128, 128);
        assertEquals(1, map.size());
        map.invalidate();
        assertEquals(0, map.size());
        assertNull(map.get("minecraft:stone"));
    }
}
