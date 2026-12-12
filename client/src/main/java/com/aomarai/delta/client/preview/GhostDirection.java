package com.aomarai.delta.client.preview;

/**
 * The six canonical ghost-face directions (§5.2 steps 1–2) with the
 * world-space normal offset and the greedy-merge tangent axes (U, V) of
 * the face plane. Declaration order is the canonical deterministic order
 * for the diff/cull face list.
 *
 * <p>Pure data — no Minecraft types — so the mesh pipeline unit-tests
 * without a registry bootstrap (the {@link PreviewCounts} seam pattern).</p>
 */
public enum GhostDirection {
    /** −Z face: normal (0,0,−1), U=+X, V=+Y. */
    NORTH(0, 0, -1, 1, 0, 0, 0, 1, 0),
    /** +Z face: normal (0,0,1), U=+X, V=+Y. */
    SOUTH(0, 0, 1, 1, 0, 0, 0, 1, 0),
    /** −X face: normal (−1,0,0), U=+Z, V=+Y. */
    WEST(-1, 0, 0, 0, 0, 1, 0, 1, 0),
    /** +X face: normal (1,0,0), U=+Z, V=+Y. */
    EAST(1, 0, 0, 0, 0, 1, 0, 1, 0),
    /** −Y face: normal (0,−1,0), U=+X, V=+Z. */
    DOWN(0, -1, 0, 1, 0, 0, 0, 0, 1),
    /** +Y face: normal (0,1,0), U=+X, V=+Z. */
    UP(0, 1, 0, 1, 0, 0, 0, 0, 1);

    private final int dx;
    private final int dy;
    private final int dz;
    private final int ux;
    private final int uy;
    private final int uz;
    private final int vx;
    private final int vy;
    private final int vz;

    GhostDirection(int dx, int dy, int dz, int ux, int uy, int uz,
            int vx, int vy, int vz) {
        this.dx = dx;
        this.dy = dy;
        this.dz = dz;
        this.ux = ux;
        this.uy = uy;
        this.uz = uz;
        this.vx = vx;
        this.vy = vy;
        this.vz = vz;
    }

    /** World offset of the face normal — the neighbor a face looks at. */
    public int dx() {
        return dx;
    }

    public int dy() {
        return dy;
    }

    public int dz() {
        return dz;
    }

    /** U tangent axis of the face plane (the greedy-merge "along" axis). */
    public int ux() {
        return ux;
    }

    public int uy() {
        return uy;
    }

    public int uz() {
        return uz;
    }

    /** V tangent axis of the face plane (the greedy-merge "line" axis). */
    public int vx() {
        return vx;
    }

    public int vy() {
        return vy;
    }

    public int vz() {
        return vz;
    }

    /**
     * Projection of a block position onto this face's plane: the along
     * (U), line (V) and plane (normal-axis) coordinates. Merges only
     * combine faces sharing direction, plane coordinate and neighborhood.
     */
    public long alongCoordinate(long x, long y, long z) {
        return x * ux + y * uy + z * uz;
    }

    public long lineCoordinate(long x, long y, long z) {
        return x * vx + y * vy + z * vz;
    }

    /**
     * The coordinate along the normal axis — the plane's identity.
     * Unsigned: the tangent axes are all positive by construction, and
     * the plane coordinate must be the REAL block coordinate (a signed
     * projection would mirror negative-normal directions, e.g. NORTH at
     * z=7 merging into a quad at z=−7).
     */
    public long planeCoordinate(long x, long y, long z) {
        return x * Math.abs(dx) + y * Math.abs(dy) + z * Math.abs(dz);
    }

    /**
     * Face-plane anchor of a block position: the boundary corner the
     * normal points at — a positive-axis face sits at the block's max
     * corner plane, a negative-axis face at its min corner plane.
     */
    public long anchorX(long x) {
        return x + Math.max(0, dx);
    }

    public long anchorY(long y) {
        return y + Math.max(0, dy);
    }

    public long anchorZ(long z) {
        return z + Math.max(0, dz);
    }
}
