package com.aomarai.delta.core;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.NullMarked;

/**
 * Magic select (M12, #233): flood-fill from a seed position over a
 * block accessor, with propagation flags and selection modes.
 *
 * <p>Propagation: face-connected (6-neighborhood), optional
 * same-block-only, optional air inclusion. The result is a
 * {@link PositionSet}; {@link #apply} combines it with an existing
 * selection per {@link Mode} (REPLACE/ADD/SUBTRACT/INTERSECT).
 * Pure: the accessor is a function, so the flood fill runs headless
 * and can be dispatched as an async task by the client.
 */
@NullMarked
public final class MagicSelect {

    /** How a flood-fill result combines with an existing selection. */
    public enum Mode {
        REPLACE,
        ADD,
        SUBTRACT,
        INTERSECT
    }

    /** Propagation flags. */
    public static final int SAME_BLOCK_ONLY = 1;
    public static final int INCLUDE_AIR = 2;
    public static final int FACE_CONNECTED = 4;

    private MagicSelect() {}

    /**
     * Flood-fill from {@code seed}. {@code blockId} maps a position
     * to its block id ("" for air). Returns the visited positions.
     * Bounded by {@code maxPositions} (config cap — a hostile seed
     * must not allocate unboundedly).
     */
    public static PositionSet floodFill(int x, int y, int z,
            Function<int[], String> blockId, int flags, int maxPositions) {
        if (maxPositions < 1) {
            throw new IllegalArgumentException("maxPositions must be >= 1");
        }
        String seedBlock = blockId.apply(new int[]{x, y, z});
        Set<Long> visited = new HashSet<>();
        Set<Long> queued = new HashSet<>();
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        queue.add(new int[]{x, y, z});
        queued.add(PositionPack.pack(x, y, z));
        while (!queue.isEmpty() && visited.size() < maxPositions) {
            int[] p = queue.poll();
            long key = PositionPack.pack(p[0], p[1], p[2]);
            String id = blockId.apply(p);
            if ((flags & SAME_BLOCK_ONLY) != 0 && !id.equals(seedBlock)) {
                continue;
            }
            if ((flags & INCLUDE_AIR) == 0 && id.isEmpty()) {
                continue;
            }
            if (!visited.add(key)) {
                continue;
            }
            for (int[] d : neighbors(p, flags)) {
                long nk = PositionPack.pack(d[0], d[1], d[2]);
                if (!visited.contains(nk) && queued.add(nk)) {
                    queue.add(d);
                }
            }
        }
        PositionSet out = new PositionSet();
        for (long key : visited) {
            out.addPacked(key);
        }
        return out;
    }

    private static List<int[]> neighbors(int[] p, int flags) {
        if ((flags & FACE_CONNECTED) != 0) {
            return List.of(
                    new int[]{p[0] + 1, p[1], p[2]},
                    new int[]{p[0] - 1, p[1], p[2]},
                    new int[]{p[0], p[1] + 1, p[2]},
                    new int[]{p[0], p[1] - 1, p[2]},
                    new int[]{p[0], p[1], p[2] + 1},
                    new int[]{p[0], p[1], p[2] - 1});
        }
        return List.of(
                new int[]{p[0] + 1, p[1], p[2]},
                new int[]{p[0] - 1, p[1], p[2]},
                new int[]{p[0], p[1] + 1, p[2]},
                new int[]{p[0], p[1] - 1, p[2]},
                new int[]{p[0], p[1], p[2] + 1},
                new int[]{p[0], p[1], p[2] - 1},
                new int[]{p[0] + 1, p[1] + 1, p[2]},
                new int[]{p[0] + 1, p[1] - 1, p[2]},
                new int[]{p[0] - 1, p[1] + 1, p[2]},
                new int[]{p[0] - 1, p[1] - 1, p[2]},
                new int[]{p[0] + 1, p[1], p[2] + 1},
                new int[]{p[0] - 1, p[1], p[2] + 1},
                new int[]{p[0] + 1, p[1], p[2] - 1},
                new int[]{p[0] - 1, p[1], p[2] - 1},
                new int[]{p[0], p[1] + 1, p[2] + 1},
                new int[]{p[0], p[1] + 1, p[2] - 1},
                new int[]{p[0], p[1] - 1, p[2] + 1},
                new int[]{p[0], p[1] - 1, p[2] - 1},
                new int[]{p[0] + 1, p[1] + 1, p[2] + 1},
                new int[]{p[0] + 1, p[1] + 1, p[2] - 1},
                new int[]{p[0] + 1, p[1] - 1, p[2] + 1},
                new int[]{p[0] + 1, p[1] - 1, p[2] - 1},
                new int[]{p[0] - 1, p[1] + 1, p[2] + 1},
                new int[]{p[0] - 1, p[1] + 1, p[2] - 1},
                new int[]{p[0] - 1, p[1] - 1, p[2] + 1},
                new int[]{p[0] - 1, p[1] - 1, p[2] - 1});
    }

    /** Combine {@code result} with {@code existing} per {@code mode}. */
    public static PositionSet apply(PositionSet existing, PositionSet result, Mode mode) {
        if (mode == Mode.REPLACE) {
            return result;
        }
        PositionSet out = new PositionSet();
        for (long k : existing.packedPositions()) {
            boolean inResult = result.containsPacked(k);
            if (mode == Mode.ADD || (mode == Mode.SUBTRACT && !inResult)
                    || (mode == Mode.INTERSECT && inResult)) {
                out.addPacked(k);
            }
        }
        if (mode == Mode.ADD) {
            for (long k : result.packedPositions()) {
                out.addPacked(k);
            }
        }
        return out;
    }
}
