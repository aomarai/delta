package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The rasterization engine contract (#225): line primitives, shape
 * containment, cutout shells, and polyhedron face extraction.
 */
class RasterizationTest {

    private static ChunkedBlockRegion region(int half) {
        return new ChunkedBlockRegion(-half, -half, -half, half, half, half);
    }

    @Test
    void rasterization2DLineHitsEndpointsAndDiagonal() {
        Set<String> cells = new HashSet<>();
        Rasterization2D.line(0, 0, 3, 3, (x, y) -> cells.add(x + "," + y));
        assertTrue(cells.contains("0,0"));
        assertTrue(cells.contains("3,3"));
        assertEquals(4, cells.size());
    }

    @Test
    void rasterization3DLineAxisAligned() {
        Set<String> cells = new HashSet<>();
        Rasterization3D.line(0, 0, 0, 4, 0, 0,
                (x, y, z) -> cells.add(x + "," + y + "," + z));
        assertEquals(5, cells.size());
        assertTrue(cells.contains("0,0,0"));
        assertTrue(cells.contains("4,0,0"));
    }

    @Test
    void sphereContainsCenterAndNotFar() {
        ChunkedBlockRegion region = region(8);
        ShapeRasterizer.rasterize(ShapeParameters.sphere(0, 0, 0, 3, 7), region);
        assertEquals(7, region.get(0, 0, 0));
        assertEquals(ChunkedBlockRegion.EMPTY, region.get(4, 0, 0));
        assertTrue(region.nonEmptyCount() > 30);
    }

    @Test
    void cylinderRespectsHeight() {
        ChunkedBlockRegion region = region(8);
        ShapeRasterizer.rasterize(new ShapeParameters(ShapeKind.CYLINDER, 0, 0, 0,
                3, 4, 2, 0, 0, 5, false), region);
        assertEquals(5, region.get(0, 2, 0));
        assertEquals(ChunkedBlockRegion.EMPTY, region.get(0, 3, 0));
        assertEquals(ChunkedBlockRegion.EMPTY, region.get(4, 0, 0));
    }

    @Test
    void torusIsARing() {
        ChunkedBlockRegion region = region(8);
        ShapeRasterizer.rasterize(new ShapeParameters(ShapeKind.TORUS, 0, 0, 0,
                4, 1, 2, 0, 0, 3, false), region);
        assertEquals(3, region.get(4, 0, 0)); // on the ring
        assertEquals(ChunkedBlockRegion.EMPTY, region.get(0, 0, 0)); // center is empty
    }

    @Test
    void coneTapersToApex() {
        ChunkedBlockRegion region = region(8);
        ShapeRasterizer.rasterize(new ShapeParameters(ShapeKind.CONE, 0, 0, 0,
                4, 6, 2, 0, 0, 6, false), region);
        assertEquals(6, region.get(0, 3, 0)); // apex cell
        assertEquals(6, region.get(4, -3, 0)); // base rim
        assertEquals(ChunkedBlockRegion.EMPTY, region.get(4, 3, 0)); // no base at apex
    }

    @Test
    void polygonPrismHasSides() {
        ChunkedBlockRegion region = region(8);
        ShapeRasterizer.rasterize(new ShapeParameters(ShapeKind.REGULAR_POLYGON, 0, 0, 0,
                3, 2, 2, 6, 0, 8, false), region);
        assertEquals(8, region.get(0, 0, 0));
        assertEquals(8, region.get(3, 0, 0)); // on a vertex
        assertEquals(ChunkedBlockRegion.EMPTY, region.get(2, 2, 0)); // outside an edge
        assertTrue(region.nonEmptyCount() > 0);
    }

    @Test
    void polyhedraContainCenterAndExcludeFar() {
        for (ShapeKind kind : new ShapeKind[]{ShapeKind.DODECAHEDRON, ShapeKind.ICOSAHEDRON,
                ShapeKind.OCTAHEDRON}) {
            ChunkedBlockRegion region = region(8);
            ShapeRasterizer.rasterize(new ShapeParameters(kind, 0, 0, 0,
                    3, 0, 2, 0, 0, 9, false), region);
            assertEquals(9, region.get(0, 0, 0), kind + " center");
            assertEquals(ChunkedBlockRegion.EMPTY, region.get(5, 0, 0), kind + " far");
        }
    }

    @Test
    void cutoutWritesShellOnly() {
        ChunkedBlockRegion cutout = region(8);
        ChunkedBlockRegion solid = region(8);
        ShapeRasterizer.rasterize(new ShapeParameters(ShapeKind.SPHERE, 0, 0, 0,
                3, 0, 2, 0, 0, 4, true), cutout);
        ShapeRasterizer.rasterize(ShapeParameters.sphere(0, 0, 0, 3, 4), solid);
        assertEquals(ChunkedBlockRegion.EMPTY, cutout.get(0, 0, 0)); // interior hollow
        assertEquals(4, cutout.get(3, 0, 0)); // shell
        assertTrue(cutout.nonEmptyCount() < solid.nonEmptyCount());
    }

    @Test
    void supersphereExponent2IsSphere() {
        ChunkedBlockRegion a = region(8);
        ChunkedBlockRegion b = region(8);
        ShapeRasterizer.rasterize(ShapeParameters.sphere(0, 0, 0, 3, 1), a);
        ShapeRasterizer.rasterize(new ShapeParameters(ShapeKind.SUPERSPHERE, 0, 0, 0,
                3, 0, 2, 0, 0, 1, false), b);
        assertEquals(a.nonEmptyCount(), b.nonEmptyCount());
    }
}
