package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class EditorExtrasTest {

    @Test
    void hotbarManagerSwapsAndValidates() {
        HotbarManager hotbar = new HotbarManager();
        hotbar.set(0, "fill");
        hotbar.set(1, "replace");
        hotbar.swap(0, 1);
        assertEquals("replace", hotbar.get(0));
        assertEquals("fill", hotbar.get(1));
        assertThrows(IllegalArgumentException.class, () -> hotbar.set(9, "x"));
    }

    @Test
    void viewManagerStoresViews() {
        View.ViewManager views = new View.ViewManager();
        views.save(new View.ViewData("home", 1, 2, 3, 90f, 0f));
        assertTrue(views.get("home").isPresent());
        views.remove("home");
        assertTrue(views.get("home").isEmpty());
    }

    @Test
    void blueNoiseIsDeterministic() {
        BlueNoiseArray a = new BlueNoiseArray(42);
        BlueNoiseArray b = new BlueNoiseArray(42);
        assertEquals(a.at(10, 10), b.at(10, 10));
        assertEquals(BlueNoiseArray.SIZE * BlueNoiseArray.SIZE, a.all().size());
    }

    @Test
    void flightSpeedClamps() {
        FlightSpeedAdjustment speed = new FlightSpeedAdjustment(100.0);
        assertEquals(FlightSpeedAdjustment.MAX_SPEED, speed.speed());
        assertEquals(FlightSpeedAdjustment.MAX_SPEED, speed.increase());
    }

    @Test
    void tutorialAndStyleManagersHoldEntries() {
        EditorExtras.Tutorial tutorial = new EditorExtras.Tutorial();
        tutorial.add(new EditorExtras.TutorialStep("delta.tutorial.1", "delta.tutorial.1.body"));
        assertEquals(1, tutorial.size());
        EditorExtras.StyleManager styles = new EditorExtras.StyleManager();
        styles.save(new EditorExtras.StyleEntry("default", "delta:default"));
        assertEquals(1, styles.all().size());
    }

    @Test
    void biomeDataAndCleaner() {
        EditorExtras.BiomeDataManager biomes = new EditorExtras.BiomeDataManager();
        biomes.put("plains", 64);
        assertEquals(64, biomes.heightHint("plains").orElseThrow());
        EditorExtras.GlobalCleaner cleaner = new EditorExtras.GlobalCleaner();
        cleaner.clean();
        assertEquals(1, cleaner.cleanups());
    }
}
