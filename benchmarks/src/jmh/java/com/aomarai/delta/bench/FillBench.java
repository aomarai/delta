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
 * Fill-family kernels (§18.7 scenarios 1–3): uniform fill at up to 10M
 * positions, masked replace over a mostly non-matching region, noise brush,
 * and RLE apply. Allocation per section comes from the JMH gc profiler
 * ({@code -prof gc}); inputs are built once per fork in {@code @Setup}.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
public class FillBench {

    @Param({"100000", "1000000", "10000000"})
    public int length;

    long[] positions;
    int[] states;
    long[] mask;
    int[] world;
    long[] runStarts;
    int[] runLengths;
    int[] runStates;
    int runCount;

    @Setup
    public void setUp() {
        int sections = Math.max(1, length / Kernels.SECTION_SIZE);
        positions = new long[length];
        states = new int[length];
        mask = new long[(length + 63) / 64];
        world = new int[sections * Kernels.SECTION_SIZE];
        long seed = 0xDEADBEEFL;
        for (int i = 0; i < length; i++) {
            seed = Kernels.lcg(seed);
            int section = Kernels.nextInt(seed, sections);
            seed = Kernels.lcg(seed);
            int local = Kernels.nextInt(seed, Kernels.SECTION_SIZE);
            positions[i] = ((long) section << Kernels.LOCAL_BITS) | local;
            seed = Kernels.lcg(seed);
            states[i] = Kernels.nextInt(seed, 256);
        }
        // Masked replace: every 10th position matches (mostly non-matching).
        for (int i = 0; i < length; i += 10) {
            mask[i >>> 6] |= 1L << (i & 63);
        }
        // RLE: ~1% of positions as runs within single sections.
        runCount = Math.max(1, length / 100);
        runStarts = new long[runCount];
        runLengths = new int[runCount];
        runStates = new int[runCount];
        for (int r = 0; r < runCount; r++) {
            seed = Kernels.lcg(seed);
            int section = Kernels.nextInt(seed, sections);
            seed = Kernels.lcg(seed);
            int local = Kernels.nextInt(seed, Kernels.SECTION_SIZE);
            seed = Kernels.lcg(seed);
            int runLen = 1 + Kernels.nextInt(seed, Math.min(64, Kernels.SECTION_SIZE - local));
            runStarts[r] = ((long) section << Kernels.LOCAL_BITS) | local;
            runLengths[r] = runLen;
            seed = Kernels.lcg(seed);
            runStates[r] = Kernels.nextInt(seed, 256);
        }
    }

    @Benchmark
    public void uniformFill() {
        Kernels.uniformFill(positions, length, world, 1);
    }

    @Benchmark
    public void maskedReplace10pct() {
        Kernels.maskedReplace(positions, length, mask, world, 2);
    }

    @Benchmark
    public void noiseBrush() {
        Kernels.noiseBrush(positions, states, length, world);
    }

    @Benchmark
    public void rleApply() {
        Kernels.applyRle(runStarts, runLengths, runStates, runCount, world);
    }
}
