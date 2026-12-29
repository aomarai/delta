package com.aomarai.delta.core;

import java.util.List;
import java.util.function.Predicate;
import org.jspecify.annotations.NullMarked;

/**
 * Painters (M12, #234): brush, noise, biome, gradient, and script
 * brush. All paint into a {@link ChunkedBlockRegion} via the
 * {@link BrushShape} cross-sections and the falloff curve; type-
 * replace and copy-properties are predicates over the current
 * block id. Pure: the caller supplies the current-block accessor
 * for type-replace.
 */
@NullMarked
public final class Painter {

    private Painter() {}

    /** Paint a brush at a center into {@code region}. */
    public static void brush(ChunkedBlockRegion region, int cx, int cy, int cz,
            BrushShape shape, double radius, int blockId, BrushFalloff falloff) {
        int reach = (int) Math.ceil(radius);
        ChunkedBlockRegion scratch = new ChunkedBlockRegion(
                cx - reach, cy - reach, cz - reach, cx + reach, cy + reach, cz + reach);
        ShapeRasterizer.rasterize(shape.at(cx, cy, cz, radius, blockId), scratch);
        for (int x = cx - reach; x <= cx + reach; x++) {
            for (int y = cy - reach; y <= cy + reach; y++) {
                for (int z = cz - reach; z <= cz + reach; z++) {
                    if (scratch.get(x, y, z) == ChunkedBlockRegion.EMPTY) {
                        continue;
                    }
                    double dist = Math.sqrt((double) (x - cx) * (x - cx)
                            + (double) (y - cy) * (y - cy)
                            + (double) (z - cz) * (z - cz));
                    if (falloff.test(dist / radius)) {
                        region.set(x, y, z, blockId);
                    }
                }
            }
        }
    }

    /** Type-replace: paint only where the current block matches. */
    public static void brushTypeReplace(ChunkedBlockRegion region, int cx, int cy, int cz,
            BrushShape shape, double radius, int blockId, BrushFalloff falloff,
            java.util.function.Function<int[], Integer> currentBlock,
            Predicate<Integer> matches) {
        int reach = (int) Math.ceil(radius);
        ChunkedBlockRegion scratch = new ChunkedBlockRegion(
                cx - reach, cy - reach, cz - reach, cx + reach, cy + reach, cz + reach);
        ShapeRasterizer.rasterize(shape.at(cx, cy, cz, radius, blockId), scratch);
        for (int x = cx - reach; x <= cx + reach; x++) {
            for (int y = cy - reach; y <= cy + reach; y++) {
                for (int z = cz - reach; z <= cz + reach; z++) {
                    if (scratch.get(x, y, z) == ChunkedBlockRegion.EMPTY
                            || !matches.test(currentBlock.apply(new int[]{x, y, z}))) {
                        continue;
                    }
                    double dist = Math.sqrt((double) (x - cx) * (x - cx)
                            + (double) (y - cy) * (y - cy)
                            + (double) (z - cz) * (z - cz));
                    if (falloff.test(dist / radius)) {
                        region.set(x, y, z, blockId);
                    }
                }
            }
        }
    }

    /** Noise painter: pick from {@code palette} by noise value. */
    public static void noise(ChunkedBlockRegion region, int cx, int cy, int cz,
            double radius, List<Integer> palette, long seed) {
        int reach = (int) Math.ceil(radius);
        for (int x = cx - reach; x <= cx + reach; x++) {
            for (int y = cy - reach; y <= cy + reach; y++) {
                for (int z = cz - reach; z <= cz + reach; z++) {
                    double d = Math.sqrt((double) (x - cx) * (x - cx)
                            + (double) (y - cy) * (y - cy)
                            + (double) (z - cz) * (z - cz));
                    if (d > radius) {
                        continue;
                    }
                    double v = Noise.noise3(x * 0.1, y * 0.1, z * 0.1, seed);
                    int idx = (int) (v * palette.size());
                    if (idx >= palette.size()) {
                        idx = palette.size() - 1;
                    }
                    region.set(x, y, z, palette.get(idx));
                }
            }
        }
    }

    /** Gradient painter: blend {@code from} to {@code to} by height. */
    public static void gradient(ChunkedBlockRegion region, int cx, int cy, int cz,
            double radius, int from, int to) {
        int reach = (int) Math.ceil(radius);
        for (int x = cx - reach; x <= cx + reach; x++) {
            for (int y = cy - reach; y <= cy + reach; y++) {
                for (int z = cz - reach; z <= cz + reach; z++) {
                    double d = Math.sqrt((double) (x - cx) * (x - cx)
                            + (double) (y - cy) * (y - cy)
                            + (double) (z - cz) * (z - cz));
                    if (d > radius) {
                        continue;
                    }
                    region.set(x, y, z, y >= cy ? to : from);
                }
            }
        }
    }

    /** Biome painter: assign biome ids by height bands. */
    public static void biome(ChunkedBlockRegion region, int cx, int cy, int cz,
            double radius, List<Integer> biomeByBand, int bandHeight) {
        int reach = (int) Math.ceil(radius);
        for (int x = cx - reach; x <= cx + reach; x++) {
            for (int y = cy - reach; y <= cy + reach; y++) {
                for (int z = cz - reach; z <= cz + reach; z++) {
                    double d = Math.sqrt((double) (x - cx) * (x - cx)
                            + (double) (y - cy) * (y - cy)
                            + (double) (z - cz) * (z - cz));
                    if (d > radius) {
                        continue;
                    }
                    int band = (int) Math.floorDiv(y, bandHeight);
                    int idx = Math.max(0, Math.min(biomeByBand.size() - 1, band));
                    region.set(x, y, z, biomeByBand.get(idx));
                }
            }
        }
    }

    /** Script brush: paint where the expression evaluates above 0.5. */
    public static void script(ChunkedBlockRegion region, int cx, int cy, int cz,
            double radius, int blockId, Expression script) {
        int reach = (int) Math.ceil(radius);
        for (int x = cx - reach; x <= cx + reach; x++) {
            for (int y = cy - reach; y <= cy + reach; y++) {
                for (int z = cz - reach; z <= cz + reach; z++) {
                    double d = Math.sqrt((double) (x - cx) * (x - cx)
                            + (double) (y - cy) * (y - cy)
                            + (double) (z - cz) * (z - cz));
                    if (d > radius) {
                        continue;
                    }
                    double falloff = 1.0 - d / radius;
                    double v = script.evaluate(new Expression.Context(
                            x - cx, y - cy, z - cz, d, falloff));
                    if (v > 0.5) {
                        region.set(x, y, z, blockId);
                    }
                }
            }
        }
    }

    /** Falloff curve: whether a normalized distance should paint. */
    @FunctionalInterface
    public interface BrushFalloff {
        boolean test(double normalizedDistance);
    }

    public static final BrushFalloff FULL = d -> true;
    public static final BrushFalloff HALF = d -> d < 0.5;
}
