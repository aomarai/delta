package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The pure Chebyshev-square overlap behind the spawn adapter (#145,
 * §19.8 :1572-1573): the vanilla geometry is javap-verified against
 * 1.21.11 / NeoForge 21.11.48 — {@code max(|dx|, |dz|) <= radius}, a
 * SQUARE (corners protected, not a diamond), no y check. The MC-facing
 * path (dedicated-server gate, respawn dimension, radius source) is
 * proven by the E2E protection leg; unit tests cover the geometry,
 * including negative coordinates and exact boundary distances.
 */
class SpawnProtectionAdapterTest {

    @Test
    void selectionInsideSquareIsProtected() {
        assertTrue(SpawnProtectionAdapter.overlapsSquare(0, 3, 0, 3, 0, 0, 16));
    }

    @Test
    void exactRadiusBoundaryIsProtected() {
        // |dx| == radius is protected (the vanilla comparison is <=).
        assertTrue(SpawnProtectionAdapter.overlapsSquare(16, 16, 0, 0, 0, 0, 16));
        assertTrue(SpawnProtectionAdapter.overlapsSquare(-16, -16, 0, 0, 0, 0, 16));
        // One past the boundary is not.
        assertFalse(SpawnProtectionAdapter.overlapsSquare(17, 17, 0, 0, 0, 0, 16));
        assertFalse(SpawnProtectionAdapter.overlapsSquare(-17, -17, 0, 0, 0, 0, 16));
    }

    @Test
    void disjointSelectionIsNotProtected() {
        assertFalse(SpawnProtectionAdapter.overlapsSquare(100, 120, 100, 120, 0, 0, 16));
    }

    @Test
    void negativeCoordinatesAndOffsetSpawn() {
        // Spawn (-10, 250), radius 16 -> square x [-26, 6], z [234, 266].
        assertTrue(SpawnProtectionAdapter.overlapsSquare(-26, -20, 234, 240, -10, 250, 16));
        // Fully west of the square: maxX -30 < -26.
        assertFalse(SpawnProtectionAdapter.overlapsSquare(-40, -30, 234, 240, -10, 250, 16));
        // Fully north of the square: minZ 267 > 266.
        assertFalse(SpawnProtectionAdapter.overlapsSquare(-26, -20, 267, 270, -10, 250, 16));
    }

    @Test
    void straddlingSelectionOverlaps() {
        // Starts inside the square and extends far past it.
        assertTrue(SpawnProtectionAdapter.overlapsSquare(8, 1000, 8, 1000, 0, 0, 16));
        // Completely surrounds the square.
        assertTrue(SpawnProtectionAdapter.overlapsSquare(-100, 100, -100, 100, 0, 0, 16));
    }

    @Test
    void chebyshevSquareNotDiamond() {
        // (16, 16): the square CORNER — Euclidean distance would be ~22.6
        // (outside a circle), Chebyshev max(16, 16) == 16 (protected).
        assertTrue(SpawnProtectionAdapter.overlapsSquare(16, 16, 16, 16, 0, 0, 16));
        // (16, 17): |dz| one past the radius — not protected.
        assertFalse(SpawnProtectionAdapter.overlapsSquare(16, 16, 17, 17, 0, 0, 16));
    }

    @Test
    void nonPositiveRadiusProtectsNothing() {
        assertFalse(SpawnProtectionAdapter.overlapsSquare(0, 0, 0, 0, 0, 0, 0));
        assertFalse(SpawnProtectionAdapter.overlapsSquare(0, 0, 0, 0, 0, 0, -3));
    }
}
