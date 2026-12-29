package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SurfaceOpsTest {

    @Test
    void catmullRomPassesThroughPoints() {
        double[][] points = {{0, 0}, {1, 1}, {2, 0}, {3, 1}};
        double[] atStart = CatmullRom.evaluate(points, 0, 0.0);
        assertEquals(0.0, atStart[0], 1e-9);
        assertEquals(0.0, atStart[1], 1e-9);
        double[] atEnd = CatmullRom.evaluate(points, 2, 1.0);
        assertEquals(3.0, atEnd[0], 1e-9);
        assertEquals(1.0, atEnd[1], 1e-9);
    }

    @Test
    void easingsBounded() {
        assertEquals(0.0, CatmullRom.ease(CatmullRom.Easing.SMOOTHSTEP, 0.0));
        assertEquals(1.0, CatmullRom.ease(CatmullRom.Easing.SMOOTHSTEP, 1.0));
        assertEquals(0.5, CatmullRom.ease(CatmullRom.Easing.SMOOTHSTEP, 0.5), 1e-9);
    }

    @Test
    void surfaceOps() {
        assertEquals(5, SurfaceOps.elevation(3, 2));
        assertEquals(4, SurfaceOps.smooth(4, 4, 4, 4, 4));
        assertEquals(7, SurfaceOps.weld(3, 7));
        assertEquals(5, SurfaceOps.melt(3, 7));
        assertEquals(2, SurfaceOps.blend(0, 4, 0.5));
    }

    @Test
    void floodfillDetectsLeak() {
        SurfaceOps.FloodResult sealed = SurfaceOps.floodfill(1, 1, 1,
                p -> p[0] >= 1 && p[0] <= 1 && p[1] >= 1 && p[1] <= 1 && p[2] >= 1 && p[2] <= 1,
                0, 0, 0, 2, 2, 2, 100);
        assertTrue(!sealed.leaked());
        SurfaceOps.FloodResult open = SurfaceOps.floodfill(1, 1, 1,
                p -> true, 0, 0, 0, 2, 2, 2, 100);
        assertTrue(open.leaked());
    }
}
