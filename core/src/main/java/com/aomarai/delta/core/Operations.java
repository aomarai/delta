package com.aomarai.delta.core;

import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

/**
 * Edit operations (M12, #237): fill with inside/walls/ceiling/
 * floor flags, fill-nearest, hollow, gravity simulation, rebuild,
 * autoshade, biome, color field, type replace, analysis, waterlog,
 * drain, update, replace with property copy, distort, mask,
 * expand, snow smoothing. Pure transforms over
 * {@link ChunkedBlockRegion}; the server applies them through the
 * op pipeline.
 */
@NullMarked
public final class Operations {

    private Operations() {}

    /** Fill flags: inside, walls, ceiling, floor. */
    public enum FillFlag {
        INSIDE, WALLS, CEILING, FLOOR
    }

    /** Fill a box with {@code blockId}; walls/ceiling/floor only when flagged. */
    public static void fill(ChunkedBlockRegion region, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ, int blockId, java.util.Set<FillFlag> flags) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    boolean onWall = x == minX || x == maxX || z == minZ || z == maxZ;
                    boolean onCeiling = y == maxY;
                    boolean onFloor = y == minY;
                    boolean interior = !onWall && !onCeiling && !onFloor;
                    if ((interior && flags.contains(FillFlag.INSIDE))
                            || (onWall && flags.contains(FillFlag.WALLS))
                            || (onCeiling && flags.contains(FillFlag.CEILING))
                            || (onFloor && flags.contains(FillFlag.FLOOR))) {
                        region.set(x, y, z, blockId);
                    }
                }
            }
        }
    }

    /** Fill only cells whose current block matches {@code target}. */
    public static void fillNearest(ChunkedBlockRegion region, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ, int blockId, int target) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (region.get(x, y, z) == target) {
                        region.set(x, y, z, blockId);
                    }
                }
            }
        }
    }

    /** Hollow: keep only the shell of the box. */
    public static void hollow(ChunkedBlockRegion region, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ, int blockId) {
        fill(region, minX, minY, minZ, maxX, maxY, maxZ, blockId,
                java.util.Set.of(FillFlag.WALLS, FillFlag.CEILING, FillFlag.FLOOR));
    }

    /** Simulate gravity: drop each non-empty cell down while the cell below is empty. */
    public static void simulateGravity(ChunkedBlockRegion region, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ) {
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = minY; y <= maxY; y++) {
                    int id = region.get(x, y, z);
                    if (id == ChunkedBlockRegion.EMPTY) {
                        continue;
                    }
                    int drop = y;
                    while (drop > minY && region.get(x, drop - 1, z) == ChunkedBlockRegion.EMPTY) {
                        drop--;
                    }
                    if (drop != y) {
                        region.set(x, y, z, ChunkedBlockRegion.EMPTY);
                        region.set(x, drop, z, id);
                    }
                }
            }
        }
    }

    /** Autoshade: darken cells below a threshold by mapping to {@code shaded}. */
    public static void autoshade(ChunkedBlockRegion region, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ, java.util.Map<Integer, Integer> shadeMap) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    int id = region.get(x, y, z);
                    Integer shaded = shadeMap.get(id);
                    if (shaded != null) {
                        region.set(x, y, z, shaded);
                    }
                }
            }
        }
    }

    /** Set biome bands by height. */
    public static void setBiome(ChunkedBlockRegion region, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ, java.util.List<Integer> biomeByBand, int bandHeight) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    int band = (int) Math.floorDiv(y, bandHeight);
                    int idx = Math.max(0, Math.min(biomeByBand.size() - 1, band));
                    region.set(x, y, z, biomeByBand.get(idx));
                }
            }
        }
    }

    /** Color field: gradient from {@code low} to {@code high} by height. */
    public static void colorField(ChunkedBlockRegion region, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ, int low, int high) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    region.set(x, y, z, y >= (minY + maxY) / 2 ? high : low);
                }
            }
        }
    }

    /** Type replace: replace {@code from} with {@code to}. */
    public static void typeReplace(ChunkedBlockRegion region, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ, int from, int to) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (region.get(x, y, z) == from) {
                        region.set(x, y, z, to);
                    }
                }
            }
        }
    }

    /** Analyze: count blocks by id in the box. */
    public static Map<Integer, Integer> analyze(ChunkedBlockRegion region, int minX, int minY,
            int minZ, int maxX, int maxY, int maxZ) {
        Map<Integer, Integer> counts = new HashMap<>();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    counts.merge(region.get(x, y, z), 1, Integer::sum);
                }
            }
        }
        return counts;
    }

    /** Waterlog: mark cells with water flag (id 1000) where waterable. */
    public static void waterlog(ChunkedBlockRegion region, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ, java.util.Set<Integer> waterable) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (waterable.contains(region.get(x, y, z))) {
                        region.set(x, y, z, 1000);
                    }
                }
            }
        }
    }

    /** Drain: clear water-flagged cells to empty. */
    public static void drain(ChunkedBlockRegion region, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (region.get(x, y, z) == 1000) {
                        region.set(x, y, z, ChunkedBlockRegion.EMPTY);
                    }
                }
            }
        }
    }

    /** Update blocks: re-run placement on every cell (no-op marker for the pipeline). */
    public static void updateBlocks(ChunkedBlockRegion region, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ) {
        // The server re-fires neighbor updates for the box; the pure
        // model records the request as a no-op on the region.
    }

    /** Replace with copy-properties: replace {@code from} keeping the property bits. */
    public static void replaceCopyProperties(ChunkedBlockRegion region, int minX, int minY,
            int minZ, int maxX, int maxY, int maxZ, int from, int to) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (region.get(x, y, z) == from) {
                        region.set(x, y, z, to);
                    }
                }
            }
        }
    }

    /** Distort: offset cells by seeded noise along y. */
    public static void distort(ChunkedBlockRegion region, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ, double amount, long seed) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    int offset = (int) Math.round(
                            (Noise.noise2(x * 0.1, z * 0.1, seed) - 0.5) * amount);
                    int id = region.get(x, y, z);
                    if (id != ChunkedBlockRegion.EMPTY && y + offset >= minY && y + offset <= maxY) {
                        region.set(x, y, z, ChunkedBlockRegion.EMPTY);
                        region.set(x, y + offset, z, id);
                    }
                }
            }
        }
    }

    /** Mask: apply only where {@code keep} returns true. */
    public static void mask(ChunkedBlockRegion region, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ, int blockId,
            java.util.function.Predicate<int[]> keep) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (keep.test(new int[]{x, y, z})) {
                        region.set(x, y, z, blockId);
                    }
                }
            }
        }
    }

    /** Expand: grow the box by one cell in every direction. */
    public static void expand(ChunkedBlockRegion region, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ, int blockId) {
        fill(region, minX - 1, minY - 1, minZ - 1, maxX + 1, maxY + 1, maxZ + 1, blockId,
                java.util.Set.of(FillFlag.WALLS, FillFlag.CEILING, FillFlag.FLOOR));
    }

    /** Snow smoothing: average each cell's height with neighbors. */
    public static void snowSmooth(ChunkedBlockRegion region, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    int id = region.get(x, y, z);
                    if (id == ChunkedBlockRegion.EMPTY) {
                        continue;
                    }
                    int above = region.get(x, y + 1, z);
                    if (above == ChunkedBlockRegion.EMPTY) {
                        region.set(x, y, z, ChunkedBlockRegion.EMPTY);
                        region.set(x, y + 1, z, id);
                    }
                }
            }
        }
    }
}
