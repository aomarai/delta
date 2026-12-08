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
 * Transform kernel (§18.7 scenario 6): rotate 1M positions about the section
 * Y axis, writing to a pre-allocated output (allocation-free by design).
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
public class TransformBench {

    @Param({"100000", "1000000"})
    public int length;

    long[] positions;
    long[] out;

    @Setup
    public void setUp() {
        positions = new long[length];
        out = new long[length];
        long seed = 0x5EEDL;
        for (int i = 0; i < length; i++) {
            seed = Kernels.lcg(seed);
            int section = Kernels.nextInt(seed, Math.max(1, length / Kernels.SECTION_SIZE));
            seed = Kernels.lcg(seed);
            int local = Kernels.nextInt(seed, Kernels.SECTION_SIZE);
            positions[i] = ((long) section << Kernels.LOCAL_BITS) | local;
        }
    }

    @Benchmark
    public void rotateTransform() {
        Kernels.rotateTransform(positions, length, out);
    }
}
