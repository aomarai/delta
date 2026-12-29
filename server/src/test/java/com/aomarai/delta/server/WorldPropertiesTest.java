package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class WorldPropertiesTest {

    @Test
    void registerSetAck() {
        WorldProperties props = new WorldProperties();
        assertTrue(props.register("level", WorldProperties.PropertyType.INT));
        assertFalse(props.register("level", WorldProperties.PropertyType.INT));
        assertTrue(props.set(1, 2, 3, "level", 5));
        assertEquals(5, props.get(1, 2, 3, "level"));
        assertFalse(props.set(1, 2, 3, "unknown", 5));
        assertNull(props.get(9, 9, 9, "level"));
    }

    @Test
    void facingClickedOpposite() {
        assertEquals("south", CustomBlockRegistry.facingFor(
                CustomBlockRegistry.Placement.FACING_CLICKED_OPPOSITE, "north"));
        assertEquals("north", CustomBlockRegistry.facingFor(
                CustomBlockRegistry.Placement.FACING_CLICKED, "north"));
        assertEquals("down", CustomBlockRegistry.facingFor(
                CustomBlockRegistry.Placement.FACING_CLICKED_OPPOSITE, "up"));
    }
}
