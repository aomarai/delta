package com.aomarai.delta.client.preview;

/**
 * A greedy-merged ghost quad (§5.2 Level 2): a {@code width × height}
 * rectangle on the {@code direction}'s face plane, anchored at the
 * block-position corner in (U, V) space. Pure data — the worker-thread
 * mesh output unit before vertex expansion.
 */
public record GhostQuad(long x, long y, long z, GhostDirection direction,
        int width, int height) {

    /**
     * The quad's four corners as 12 floats: c0 at the face-plane anchor,
     * c1 = c0 + U·width, c2 = c1 + V·height, c3 = c0 + V·height. Winding
     * is consistent per direction; the debug quad pipeline renders both
     * sides, so v1 does not depend on it (§5.4 keeps the ghost simple:
     * single color tint plus alpha).
     */
    public float[] vertices() {
        GhostDirection d = direction;
        float ax = d.anchorX(x);
        float ay = d.anchorY(y);
        float az = d.anchorZ(z);
        float uwx = d.ux() * width;
        float uwy = d.uy() * width;
        float uwz = d.uz() * width;
        float vhx = d.vx() * height;
        float vhy = d.vy() * height;
        float vhz = d.vz() * height;
        return new float[] {
            ax, ay, az,
            ax + uwx, ay + uwy, az + uwz,
            ax + uwx + vhx, ay + uwy + vhy, az + uwz + vhz,
            ax + vhx, ay + vhy, az + vhz,
        };
    }
}
