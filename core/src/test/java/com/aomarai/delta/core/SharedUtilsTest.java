package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SharedUtilsTest {

    @Test
    void colorRoundTrip() {
        SharedUtils.Color.Rgb rgb = new SharedUtils.Color.Rgb(0.5, 0.25, 0.75);
        SharedUtils.Color.Rgb back = SharedUtils.Color.fromLab(
                SharedUtils.Color.toLab(rgb));
        assertEquals(0.5, back.r(), 0.01);
        assertEquals(0.25, back.g(), 0.01);
        assertEquals(0.75, back.b(), 0.01);
        SharedUtils.Color.Oklab oklab = SharedUtils.Color.toOklab(rgb);
        assertTrue(oklab.l() > 0 && oklab.l() < 1);
    }

    @Test
    void spriteScaling() {
        int[][] src = {{1, 2}, {3, 4}};
        int[][] scaled = SharedUtils.SpriteScaling.scale(src, 2);
        assertEquals(4, scaled.length);
        assertEquals(1, scaled[1][1]);
        int[][] rotated = SharedUtils.SpriteScaling.rotate(src, 1);
        assertEquals(2, rotated.length);
        assertEquals(3, rotated[0][0]);
    }

    @Test
    void i18nLoader() {
        SharedUtils.I18n.Table table = new SharedUtils.I18n.Table();
        table.load("hello=world\n# comment\nempty=");
        assertEquals("world", table.get("hello"));
        assertEquals("missing", table.get("missing"));
    }

    @Test
    void configWidgets() {
        assertEquals(SharedUtils.ConfigWidgets.Kind.BOOLEAN,
                SharedUtils.ConfigWidgets.kindFor(boolean.class));
        assertEquals(SharedUtils.ConfigWidgets.Kind.NUMBER,
                SharedUtils.ConfigWidgets.kindFor(int.class));
        assertEquals(SharedUtils.ConfigWidgets.Kind.ENUM,
                SharedUtils.ConfigWidgets.kindFor(java.util.concurrent.TimeUnit.class));
        assertEquals("new", SharedUtils.ConfigWidgets.migrateKey(
                "old", java.util.Map.of("old", "new")));
    }

    @Test
    void noiseExtensions() {
        double simplex = Noise.simplex2(1.5, 2.5, 42);
        assertEquals(simplex, Noise.simplex2(1.5, 2.5, 42), 0.0);
        assertTrue(Noise.worley(0.3, 0.7, 42) >= 0);
        assertTrue(Noise.voronoiEdges(0.3, 0.7, 42) >= 0);
        assertTrue(Noise.domainWarp(1, 1, 42, 1.0) >= 0);
        assertTrue(Noise.metaball(0, 0, new double[][]{{0, 0}}, 1.0) > 0);
    }
}
