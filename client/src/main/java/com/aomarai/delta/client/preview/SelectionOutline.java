package com.aomarai.delta.client.preview;

import com.aomarai.delta.core.Selection;
import net.minecraft.world.phys.Vec3;

/**
 * Selection bounding-box outline geometry (§5.2 Level 3: "outline + bbox
 * + count"): eight corners in block-boundary coordinates (min..max+1, so
 * the box hugs the blocks tightly) and twelve edges. Corners are computed
 * once per selection change, so the per-frame draw loop allocates nothing
 * beyond the gizmo overlay batch itself (AGENTS L74).
 */
public final class SelectionOutline {

    /**
     * Corner bits: bit0 = x, bit1 = y, bit2 = z (0 = min, 1 = max).
     * Edges iterate bottom face, top face, verticals — stable order.
     */
    private static final int[][] EDGES = {
            {0, 1}, {1, 3}, {3, 2}, {2, 0},
            {4, 5}, {5, 7}, {7, 6}, {6, 4},
            {0, 4}, {1, 5}, {2, 6}, {3, 7},
    };

    private final Vec3[] corners;

    private SelectionOutline(Vec3[] corners) {
        this.corners = corners;
    }

    /** Builds the outline of the selection's bounding box. */
    public static SelectionOutline of(Selection selection) {
        double minX = selection.minX();
        double minY = selection.minY();
        double minZ = selection.minZ();
        double maxX = selection.maxX() + 1;
        double maxY = selection.maxY() + 1;
        double maxZ = selection.maxZ() + 1;
        Vec3[] built = new Vec3[8];
        for (int i = 0; i < 8; i++) {
            built[i] = new Vec3(
                    (i & 1) == 0 ? minX : maxX,
                    (i & 2) == 0 ? minY : maxY,
                    (i & 4) == 0 ? minZ : maxZ);
        }
        return new SelectionOutline(built);
    }

    /** Number of outline edges (twelve). */
    public static int edgeCount() {
        return EDGES.length;
    }

    /** Corner {@code index} (0..7; bit0 = x, bit1 = y, bit2 = z). */
    public Vec3 corner(int index) {
        return corners[index];
    }

    /** Start corner of the given edge index. */
    public Vec3 start(int edge) {
        return corners[EDGES[edge][0]];
    }

    /** End corner of the given edge index. */
    public Vec3 end(int edge) {
        return corners[EDGES[edge][1]];
    }
}
