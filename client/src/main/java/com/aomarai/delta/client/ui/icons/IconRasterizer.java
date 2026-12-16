package com.aomarai.delta.client.ui.icons;

/**
 * Rasterizes {@link IconSource} strokes into ARGB pixel buffers — pure
 * geometry, no image libraries, headless-testable. The build-time baker
 * ({@link IconAtlasBaker}) uses it to produce the atlas; tests use it
 * to prove the monoline geometry directly.
 *
 * <p>Lines are Bresenham-rasterized at the target resolution with a
 * square brush whose thickness scales with the size (1 px at grid
 * resolution, 2 px at 2× — the monoline look holds across both baked
 * sizes, §32.5).
 */
public final class IconRasterizer {

    private IconRasterizer() {}

    /** Transparent-background ARGB buffer, {@code size × size}, top-left origin. */
    public static int[] rasterize(IconSource source, int size, int colorArgb) {
        if (size <= 0) {
            throw new IllegalArgumentException("size must be positive: " + size);
        }
        int[] pixels = new int[size * size];
        double scale = size / (double) source.grid();
        int thickness = Math.max(1, (int) Math.round(size / 16.0));
        for (int[] stroke : source.strokes()) {
            for (int p = 0; p + 3 < stroke.length; p += 2) {
                drawLine(pixels, size, thickness, colorArgb,
                        stroke[p] * scale, stroke[p + 1] * scale,
                        stroke[p + 2] * scale, stroke[p + 3] * scale);
            }
        }
        return pixels;
    }

    private static void drawLine(int[] pixels, int size, int thickness,
            int color, double x0, double y0, double x1, double y1) {
        int ix0 = (int) Math.round(x0);
        int iy0 = (int) Math.round(y0);
        int ix1 = (int) Math.round(x1);
        int iy1 = (int) Math.round(y1);
        int dx = Math.abs(ix1 - ix0);
        int dy = -Math.abs(iy1 - iy0);
        int sx = ix0 < ix1 ? 1 : -1;
        int sy = iy0 < iy1 ? 1 : -1;
        int err = dx + dy;
        int half = thickness / 2;
        int x = ix0;
        int y = iy0;
        while (true) {
            stamp(pixels, size, x, y, thickness, half, color);
            if (x == ix1 && y == iy1) {
                break;
            }
            int e2 = 2 * err;
            if (e2 >= dy) {
                err += dy;
                x += sx;
            }
            if (e2 <= dx) {
                err += dx;
                y += sy;
            }
        }
    }

    private static void stamp(int[] pixels, int size, int cx, int cy,
            int thickness, int half, int color) {
        for (int dy = -half; dy < thickness - half; dy++) {
            for (int dx = -half; dx < thickness - half; dx++) {
                int px = cx + dx;
                int py = cy + dy;
                if (px >= 0 && px < size && py >= 0 && py < size) {
                    pixels[py * size + px] = color;
                }
            }
        }
    }
}
