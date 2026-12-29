package com.aomarai.delta.core;

import java.util.function.BiConsumer;
import org.jspecify.annotations.NullMarked;

/**
 * 2D rasterization (M10, #225): Bresenham lines and rectangle fills.
 * Coordinates are integer grid cells; consumers receive (x, y) pairs.
 */
@NullMarked
public final class Rasterization2D {

    private Rasterization2D() {}

    /** Classic Bresenham line from (x0, y0) to (x1, y1), inclusive. */
    public static void line(int x0, int y0, int x1, int y1, BiConsumer<Integer, Integer> out) {
        int dx = Math.abs(x1 - x0);
        int dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1;
        int sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;
        int x = x0;
        int y = y0;
        while (true) {
            out.accept(x, y);
            if (x == x1 && y == y1) {
                return;
            }
            int e2 = 2 * err;
            if (e2 > -dx) {
                err -= dy;
                x += sx;
            }
            if (e2 < dx) {
                err += dx;
                y += sy;
            }
        }
    }

    /** Fill the inclusive rectangle [x0..x1] × [y0..y1]. */
    public static void fillRect(int x0, int y0, int x1, int y1, BiConsumer<Integer, Integer> out) {
        int loX = Math.min(x0, x1);
        int hiX = Math.max(x0, x1);
        int loY = Math.min(y0, y1);
        int hiY = Math.max(y0, y1);
        for (int y = loY; y <= hiY; y++) {
            for (int x = loX; x <= hiX; x++) {
                out.accept(x, y);
            }
        }
    }
}
