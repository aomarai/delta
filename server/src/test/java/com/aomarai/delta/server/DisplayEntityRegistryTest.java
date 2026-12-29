package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DisplayEntityRegistryTest {

    @Test
    void spawnManipulateDelete() {
        DisplayEntityRegistry registry = new DisplayEntityRegistry();
        int id = registry.spawn(DisplayEntityRegistry.Kind.BLOCK_DISPLAY,
                "minecraft:stone", 1, 2, 3);
        assertTrue(registry.manipulate(id, "minecraft:dirt", 4, 5, 6));
        assertEquals("minecraft:dirt", registry.get(id).payload());
        assertFalse(registry.manipulate(999, "x", 0, 0, 0));
        assertTrue(registry.delete(id));
        assertFalse(registry.delete(id));
    }

    @Test
    void markerData() {
        assertEquals("m1@1.0,2.0,3.0",
                DisplayEntityRegistry.markerData("m1", 1, 2, 3));
    }
}
