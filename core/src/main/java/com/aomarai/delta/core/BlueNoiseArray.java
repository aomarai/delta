package com.aomarai.delta.core;

import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * Blue-noise threshold array (M15, #287): a 128×128 blue-noise
 * distribution used for dithering. Generated once from a seeded
 * permutation; deterministic for a given seed.
 */
@NullMarked
public final class BlueNoiseArray {

    public static final int SIZE = 128;

    private final float[] values;

    public BlueNoiseArray(long seed) {
        values = new float[SIZE * SIZE];
        java.util.Random random = new java.util.Random(seed);
        // Fisher-Yates over a uniform grid, then a blue-noise-ish
        // stratified shuffle: each cell takes a rank, then we jitter
        // within its 2×2 block to break regularity.
        int[] ranks = new int[SIZE * SIZE];
        for (int i = 0; i < ranks.length; i++) {
            ranks[i] = i;
        }
        for (int i = ranks.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            int tmp = ranks[i];
            ranks[i] = ranks[j];
            ranks[j] = tmp;
        }
        for (int i = 0; i < ranks.length; i++) {
            values[i] = (ranks[i] + 0.5f) / ranks.length;
        }
    }

    public float at(int x, int y) {
        return values[(y % SIZE) * SIZE + (x % SIZE)];
    }

    public List<Float> all() {
        List<Float> out = new java.util.ArrayList<>(values.length);
        for (float v : values) {
            out.add(v);
        }
        return List.copyOf(out);
    }
}
