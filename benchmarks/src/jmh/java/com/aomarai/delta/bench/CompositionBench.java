package com.aomarai.delta.bench;

import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * Patch composition kernels (§18.7 scenarios 4–5): composing two large
 * sparse patches and inverting a dense patch. Composition allocates its
 * merged output by design; dense inversion uses pre-allocated outputs.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
public class CompositionBench {

    /** Two patches of 500k positions each (1M merged worst case). */
    static final int PATCH_LEN = 500_000;

    long[] aPos;
    int[] aState;
    long[] bPos;
    int[] bState;
    int[] denseIn;
    int[] oldStates;
    int[] outOld;

    @Setup
    public void setUp() {
        aPos = new long[PATCH_LEN];
        aState = new int[PATCH_LEN];
        bPos = new long[PATCH_LEN];
        bState = new int[PATCH_LEN];
        long seed = 0xC0FFEEEL;
        for (int i = 0; i < PATCH_LEN; i++) {
            seed = Kernels.lcg(seed);
            aPos[i] = (Math.abs(seed) >>> 1) & 0x7FFFFFFFFFFFL;
            seed = Kernels.lcg(seed);
            aState[i] = Kernels.nextInt(seed, 256);
            bPos[i] = aPos[i] ^ 0x1000L; // heavy overlap with A (different sections)
            seed = Kernels.lcg(seed);
            bState[i] = Kernels.nextInt(seed, 256);
        }
        java.util.Arrays.sort(aPos);
        java.util.Arrays.sort(bPos);
        denseIn = new int[Kernels.SECTION_SIZE];
        oldStates = new int[Kernels.SECTION_SIZE];
        outOld = new int[Kernels.SECTION_SIZE];
        for (int i = 0; i < Kernels.SECTION_SIZE; i++) {
            oldStates[i] = i % 7;
            // Half the entries differ from the patch's new state.
            denseIn[i] = i % 2 == 0 ? (i % 7) + 1 : i % 7;
        }
    }

    @Benchmark
    public Kernels.Merged composeSparse2x500k() {
        return Kernels.composeSparse(aPos, aState, PATCH_LEN, bPos, bState, PATCH_LEN);
    }

    @Benchmark
    public int invertDense() {
        return Kernels.invertDense(denseIn, oldStates, outOld);
    }
}
