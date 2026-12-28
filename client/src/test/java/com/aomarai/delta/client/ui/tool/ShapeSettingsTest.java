package com.aomarai.delta.client.ui.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.Selection;
import com.aomarai.delta.core.SelectionAxis;
import org.junit.jupiter.api.Test;

/**
 * The shape settings (#216, §3.3): drag-radius override, auto height,
 * and per-shape selection construction. Pure — no bootstrap.
 */
class ShapeSettingsTest {

    @Test
    void defaultsAreBoxRadiusThree() {
        assertEquals(ShapeSettings.Shape.BOX, ShapeSettings.DEFAULT.shape());
        assertEquals(3, ShapeSettings.DEFAULT.radius());
        assertEquals(SelectionAxis.Y, ShapeSettings.DEFAULT.axis());
        assertEquals(6, ShapeSettings.DEFAULT.sides());
    }

    @Test
    void sphereUsesDragRadius() {
        ShapeSettings s = new ShapeSettings(
                ShapeSettings.Shape.SPHERE, 3, 0, SelectionAxis.Y, false, 6);
        Selection sel = s.toSelection(10, 10, 10, 4);
        assertTrue(sel.contains(14, 10, 10)); // drag radius wins
        assertEquals(6, sel.minX());
    }

    @Test
    void bareClickFallsBackToPanelRadius() {
        ShapeSettings s = new ShapeSettings(
                ShapeSettings.Shape.SPHERE, 5, 0, SelectionAxis.Y, false, 6);
        Selection sel = s.toSelection(10, 10, 10, 0);
        assertTrue(sel.contains(15, 10, 10)); // panel radius 5
        assertTrue(sel.contains(5, 10, 10));
    }

    @Test
    void cylinderAutoHeightIsTwoRadiusPlusOne() {
        ShapeSettings s = new ShapeSettings(
                ShapeSettings.Shape.CYLINDER, 3, 0, SelectionAxis.Y, false, 6);
        Selection sel = s.toSelection(0, 0, 0, 2);
        assertEquals(-2, sel.minY()); // auto height 2*2+1 = 5
        assertEquals(2, sel.maxY());
        assertTrue(sel.contains(2, 0, 0));
    }

    @Test
    void cylinderExplicitHeightAndHollow() {
        ShapeSettings s = new ShapeSettings(
                ShapeSettings.Shape.CYLINDER, 3, 9, SelectionAxis.Y, true, 6);
        Selection sel = s.toSelection(0, 0, 0, 3);
        assertEquals(-4, sel.minY()); // height 9 span
        assertEquals(4, sel.maxY());
        assertTrue(sel.contains(3, 0, 0)); // shell rim
        assertTrue(sel.contains(2, 0, 1)); // 4+1=5 > 4, <= 9
        assertTrue(sel.contains(0, 0, 3)); // radial rim along z
        assertEquals(-3, sel.minX());
    }

    @Test
    void ellipsoidHeightIsVerticalRadius() {
        ShapeSettings s = new ShapeSettings(
                ShapeSettings.Shape.ELLIPSOID, 3, 1, SelectionAxis.Y, false, 6);
        Selection sel = s.toSelection(0, 0, 0, 3);
        assertEquals(1, sel.maxY()); // height 1 -> vertical radius 1
        assertTrue(sel.contains(3, 0, 0));
        assertTrue(sel.contains(0, 1, 0));
        assertTrue(sel.contains(0, 0, 3));
        assertEquals(3, sel.maxX());
    }

    @Test
    void polygonPrismBuildsRegularPolygon() {
        ShapeSettings s = new ShapeSettings(
                ShapeSettings.Shape.POLYGON_PRISM, 3, 0, SelectionAxis.Y, false, 6);
        Selection sel = s.toSelection(10, 10, 10, 3);
        assertTrue(sel.contains(10, 10, 10)); // center
        assertTrue(sel.contains(12, 10, 10)); // just inside the +x edge
        assertTrue(sel.contains(8, 10, 10)); // just inside the -x edge
        assertTrue(sel.contains(10, 10, 12)); // just inside the +z edge
        assertFalse(sel.contains(10, 10, 14)); // beyond the hexagon
        assertEquals(7, sel.minY()); // auto height 2*3+1 = 7, centered on 10
        assertEquals(13, sel.maxY());
    }

    @Test
    void boxHasNoToSelectionForm() {
        assertThrows(IllegalStateException.class,
                () -> ShapeSettings.DEFAULT.toSelection(0, 0, 0, 3));
    }

    @Test
    void validationRejectsBadSettings() {
        assertThrows(IllegalArgumentException.class, () -> new ShapeSettings(
                ShapeSettings.Shape.SPHERE, -1, 0, SelectionAxis.Y, false, 6));
        assertThrows(IllegalArgumentException.class, () -> new ShapeSettings(
                ShapeSettings.Shape.SPHERE, 1, -1, SelectionAxis.Y, false, 6));
        assertThrows(IllegalArgumentException.class, () -> new ShapeSettings(
                ShapeSettings.Shape.SPHERE, 1, 0, SelectionAxis.Y, false, 2));
    }
}
