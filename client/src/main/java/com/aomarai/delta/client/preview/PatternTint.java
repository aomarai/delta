package com.aomarai.delta.client.preview;

import java.util.List;

/**
 * The non-color pattern cue for ghost tints (§26.2 {@code
 * preview.pattern_mode}; AGENTS L192: "Ghost tints and diff colors must
 * be distinguishable for common color-vision deficiencies; provide
 * alternative palettes plus a patterned (non-color) mode"). Pure,
 * deterministic and allocation-free: both checkerboard tones derive from
 * the player-configured {@code preview.tint} ARGB, so the palette stays
 * the player's choice while the cue itself is luminance (alpha), never
 * hue — distinguishable under any common color-vision deficiency, and
 * under monochrome vision. (#117 item 3; #142.)
 *
 * <p>The pattern is world-locked: cell parity derives from the cell
 * corner's world coordinates in half-block units, so the checkerboard is
 * continuous across faces, quads and sections — no seam where two faces
 * meet. Parity is plain integer arithmetic on the face anchor and the
 * tangent axes (all positive unit vectors by construction), computed on
 * the mesh worker during the bounded expansion (AGENTS L74: no per-cell
 * objects).</p>
 */
public final class PatternTint {

    /** Checkerboard cell size in blocks: 2 cells per block-face edge. */
    public static final float CELL = 0.5f;

    /**
     * The dark tone's alpha as a percentage of the light tone's — the
     * checkerboard's luminance step. 35% keeps both tones translucent
     * (§5.4 ghosts blend against the world) while the alpha difference
     * stays visible against any background.
     */
    private static final int DARK_ALPHA_PERCENT = 35;

    private PatternTint() {}

    /** One section's pattern-mode expansion: geometry plus tones. */
    public record Expansion(float[] vertices, int[] colors, int cells) {
    }

    /**
     * The dark checkerboard tone of {@code lightArgb}: same RGB, alpha
     * scaled to {@link #DARK_ALPHA_PERCENT}% and clamped to at least 1
     * (alpha 0 would read as a hole, not a dark cell). Pure.
     */
    public static int dark(int lightArgb) {
        int alpha = (lightArgb >>> 24) * DARK_ALPHA_PERCENT / 100;
        if (alpha < 1) {
            alpha = 1;
        }
        return (alpha << 24) | (lightArgb & 0x00FFFFFF);
    }

    /**
     * True when the cell whose doubled world-corner coordinate sum is
     * {@code paritySum} is dark: odd sums are dark, even sums light. The
     * caller sums the three axes of {@code 2·anchor + i·U + j·V} — the
     * cell corner in half-block units — which is exact integer
     * arithmetic for block-anchored faces. Pure.
     */
    public static boolean isDark(long paritySum) {
        return (paritySum & 1L) != 0L;
    }

    /**
     * Expands source quads into the world-locked checkerboard: each quad
     * becomes a grid of {@value #CELL}-block cells (source widths are
     * whole blocks, so cells tile the quad exactly), truncated at
     * {@code cellLimit} — an over-limit caller sees the limit reached and
     * treats it as its degrade signal (§5.2 caps). Allocation is
     * pre-sized and bounded by the limit; this runs on the mesh worker.
     *
     * @param quads the section's source quads (unit or greedy-merged)
     * @param lightArgb the configured tint — the light tone
     * @param cellLimit remaining cell budget for the whole job
     * @return the expansion; {@code cells} is the emitted cell count
     */
    public static Expansion expand(List<GhostQuad> quads, int lightArgb, long cellLimit) {
        if (cellLimit <= 0L || quads.isEmpty()) {
            return new Expansion(new float[0], new int[0], 0);
        }
        int darkArgb = dark(lightArgb);
        long total = 0L;
        for (GhostQuad quad : quads) {
            total += 4L * quad.width() * quad.height(); // 2 cells per block edge
        }
        int cells = (int) Math.min(total, cellLimit);
        float[] vertices = new float[cells * 12];
        int[] colors = new int[cells * 4];
        int cell = 0;
        for (GhostQuad quad : quads) {
            if (cell >= cells) {
                break;
            }
            GhostDirection d = quad.direction();
            long ax = d.anchorX(quad.x());
            long ay = d.anchorY(quad.y());
            long az = d.anchorZ(quad.z());
            int nx = 2 * quad.width();
            int ny = 2 * quad.height();
            for (int j = 0; j < ny && cell < cells; j++) {
                for (int i = 0; i < nx && cell < cells; i++) {
                    float cu = CELL * i;
                    float cv = CELL * j;
                    float x0 = ax + d.ux() * cu + d.vx() * cv;
                    float y0 = ay + d.uy() * cu + d.vy() * cv;
                    float z0 = az + d.uz() * cu + d.vz() * cv;
                    int base = cell * 12;
                    // Same winding as GhostQuad.vertices(): c0, c0+U, c0+U+V, c0+V.
                    vertices[base] = x0;
                    vertices[base + 1] = y0;
                    vertices[base + 2] = z0;
                    vertices[base + 3] = x0 + d.ux() * CELL;
                    vertices[base + 4] = y0 + d.uy() * CELL;
                    vertices[base + 5] = z0 + d.uz() * CELL;
                    vertices[base + 6] = x0 + (d.ux() + d.vx()) * CELL;
                    vertices[base + 7] = y0 + (d.uy() + d.vy()) * CELL;
                    vertices[base + 8] = z0 + (d.uz() + d.vz()) * CELL;
                    vertices[base + 9] = x0 + d.vx() * CELL;
                    vertices[base + 10] = y0 + d.vy() * CELL;
                    vertices[base + 11] = z0 + d.vz() * CELL;
                    long parity = 2L * ax + i * d.ux() + j * d.vx()
                            + 2L * ay + i * d.uy() + j * d.vy()
                            + 2L * az + i * d.uz() + j * d.vz();
                    int argb = isDark(parity) ? darkArgb : lightArgb;
                    int cbase = cell * 4;
                    colors[cbase] = argb;
                    colors[cbase + 1] = argb;
                    colors[cbase + 2] = argb;
                    colors[cbase + 3] = argb;
                    cell++;
                }
            }
        }
        return new Expansion(vertices, colors, cell);
    }
}
