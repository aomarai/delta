package com.aomarai.delta.client.ui.icons;

import java.util.List;

/**
 * One icon's vector source (§32.5 "original monoline icon set at two
 * sizes (vector sources baked to atlases at build time)"): a name, the
 * logical grid the coordinates live on, and monoline strokes.
 *
 * <p>Points are flattened {@code [x0, y0, x1, y1, ...]} grid coordinates
 * (integers on the grid; the rasterizer scales to the target size).
 * Sources are build inputs under {@code client/icons/} — the baked
 * atlas ships, the sources stay in the repo. Pure data, headless.
 */
public record IconSource(String name, int grid, List<int[]> strokes) {

    public IconSource {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("icon name");
        }
        if (grid <= 0) {
            throw new IllegalArgumentException("grid must be positive: " + grid);
        }
        strokes = List.copyOf(strokes);
        for (int[] stroke : strokes) {
            if (stroke.length < 4 || stroke.length % 2 != 0) {
                throw new IllegalArgumentException("icon '" + name
                        + "': stroke needs >= 2 points (flat x,y pairs), got length "
                        + stroke.length);
            }
            for (int v : stroke) {
                if (v < 0 || v > grid) {
                    throw new IllegalArgumentException("icon '" + name
                            + "': point " + v + " outside grid 0.." + grid);
                }
            }
        }
    }
}
