package com.aomarai.delta.bench;

import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * Palette remap (§18.7 matrix: small vs large palettes): remap 1M state ids
 * through a mapping table. Small palette = 16 entries, large = 4096 block
 * state ids. Pre-allocated output — allocation-free by design.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
public class PaletteRemapBench {

    @Param({"16", "4096"})
    public int mappingSize;

    static final int LENGTH = 1_000_000;

    int[] states;
    int[] mapping;
    int[] out;

    @Setup
    public void setUp() {
        states = new int[LENGTH];
        mapping = new int[mappingSize];
        out = new int[LENGTH];
        long seed = 0xBEEFL;
        for (int i = 0; i < LENGTH; i++) {
            seed = Kernels.lcg(seed);
            states[i] = Kernels.nextInt(seed, mappingSize);
        }
        for (int i = 0; i < mappingSize; i++) {
            mapping[i] = (i * 7) % mappingSize;
        }
    }

    @Benchmark
    public void paletteRemap() {
        Kernels.paletteRemap(states, LENGTH, mapping, out);
    }
}
