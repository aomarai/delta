package com.aomarai.delta.core;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * Polygon prism selection (M12, #233): the freehand/lasso shape.
 * A closed XZ polygon extruded over a Y range. Fill uses even-odd
 * scanline rasterization; the prism is a {@link PositionSet}.
 */
@NullMarked
public final class PolygonPrism {

    private PolygonPrism() {}

    /**
     * Rasterize {@code polygon} (XZ points, closed implicitly) over
     * {@code yMin}..{@code yMax} inclusive. Scanline fill: for each
     * row, find edge crossings and fill between pairs.
     */
    public static PositionSet rasterize(List<int[]> polygon, int yMin, int yMax) {
        if (polygon.size() < 3) {
            throw new IllegalArgumentException("polygon needs >= 3 points");
        }
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (int[] p : polygon) {
            minX = Math.min(minX, p[0]);
            maxX = Math.max(maxX, p[0]);
            minZ = Math.min(minZ, p[1]);
            maxZ = Math.max(maxZ, p[1]);
        }
        PositionSet out = new PositionSet();
        for (int z = minZ; z <= maxZ; z++) {
            List<Integer> crossings = new ArrayList<>();
            for (int i = 0; i < polygon.size(); i++) {
                int[] a = polygon.get(i);
                int[] b = polygon.get((i + 1) % polygon.size());
                if ((a[1] > z) != (b[1] > z)) {
                    double x = a[0] + (double) (z - a[1]) * (b[0] - a[0]) / (b[1] - a[1]);
                    crossings.add((int) Math.floor(x));
                }
            }
            crossings.sort(Integer::compareTo);
            for (int i = 0; i + 1 < crossings.size(); i += 2) {
                for (int x = crossings.get(i); x <= crossings.get(i + 1); x++) {
                    for (int y = yMin; y <= yMax; y++) {
                        out.add(x, y, z);
                    }
                }
            }
        }
        // Half-open scanline rules drop apex vertices; include them.
        for (int[] p : polygon) {
            for (int y = yMin; y <= yMax; y++) {
                out.add(p[0], y, p[1]);
            }
        }
        return out;
    }
}
