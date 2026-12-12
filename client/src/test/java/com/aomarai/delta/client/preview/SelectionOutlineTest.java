package com.aomarai.delta.client.preview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

import com.aomarai.delta.core.Selection;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/**
 * Bbox outline geometry (§5.2 Level 3): twelve edges at block-boundary
 * coordinates (min..max+1), stable corner/edge order, negative-coordinate
 * safe. Vec3 is a plain value type — no registry bootstrap involved.
 */
class SelectionOutlineTest {

    @Test
    void boxOutlineHasTwelveEdgesAtBlockBoundaries() {
        SelectionOutline outline = SelectionOutline.of(Selection.box(-20, 64, -3, -5, 70, 9));

        assertEquals(12, SelectionOutline.edgeCount());
        // Corner bits: 0 = (minX, minY, minZ), 7 = (maxX+1, maxY+1, maxZ+1).
        assertEquals(new Vec3(-20, 64, -3), outline.corner(0));
        assertEquals(new Vec3(-4, 71, 10), outline.corner(7));
        // Edge 0 runs along x on the bottom face: corner 0 → corner 1.
        assertEquals(new Vec3(-20, 64, -3), outline.start(0));
        assertEquals(new Vec3(-4, 64, -3), outline.end(0));
        // Every edge connects two distinct corners.
        for (int edge = 0; edge < SelectionOutline.edgeCount(); edge++) {
            assertNotSame(outline.start(edge), outline.end(edge));
        }
    }

    @Test
    void sphereOutlineUsesTheBoundingBox() {
        SelectionOutline outline = SelectionOutline.of(Selection.sphere(100, 64, 100, 5));

        assertEquals(new Vec3(95, 59, 95), outline.corner(0));
        assertEquals(new Vec3(106, 70, 106), outline.corner(7));
    }
}
