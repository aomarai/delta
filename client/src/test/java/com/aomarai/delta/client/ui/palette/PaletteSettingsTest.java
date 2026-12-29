package com.aomarai.delta.client.ui.palette;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Config-capped recents and the active block (#231). */
class PaletteSettingsTest {

    private static PaletteIndex index() {
        return PaletteIndex.build(List.of(
                new PaletteEntry("minecraft:stone", "Stone", List.of()),
                new PaletteEntry("minecraft:dirt", "Dirt", List.of()),
                new PaletteEntry("minecraft:glass", "Glass", List.of())));
    }

    @Test
    void recentsCapComesFromSettings() {
        PaletteModel model = new PaletteModel(index(),
                new PaletteSettings(2, 64, 200));
        model.recordUse("minecraft:stone");
        model.recordUse("minecraft:dirt");
        model.recordUse("minecraft:glass");
        assertEquals(List.of("minecraft:glass", "minecraft:dirt"), model.recents());
    }

    @Test
    void pickingSetsActiveBlockAndRecordsUse() {
        PaletteModel model = new PaletteModel(index());
        assertNull(model.activeBlock());
        model.pickActiveBlock("minecraft:stone");
        assertEquals("minecraft:stone", model.activeBlock());
        assertEquals("minecraft:stone", model.recents().get(0));
    }
}
