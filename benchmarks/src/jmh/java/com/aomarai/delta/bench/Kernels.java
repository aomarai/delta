package com.aomarai.delta.bench;

/**
 * Prototype kernels for Spike A (§18.7). Standalone plain Java — NOT
 * production core types (those land in issue #23). Position packing:
 * (sectionIndex &lt;&lt; 20) | localIndex, where
 * localIndex = (y &lt;&lt; 8) | (z &lt;&lt; 4) | x. World state arrays are indexed
 * sectionIndex * 4096 + localIndex.
 */
public final class Kernels {

    public static final int SECTION_SIZE = 4096;
    public static final int LOCAL_BITS = 20;
    public static final long LOCAL_MASK = (1L << LOCAL_BITS) - 1;

    private Kernels() {
    }

    /** Deterministic LCG step for benchmark setup (never inside hot loops). */
    public static long lcg(long state) {
        return state * 6364136223846793005L + 1442695040888963407L;
    }

    /** Deterministic non-negative int in [0, bound) derived from an LCG state. */
    public static int nextInt(long seed, int bound) {
        return (int) ((Math.abs(seed) >>> 1) % bound);
    }

    /** Uniform fill: write {@code state} to every position. */
    public static void uniformFill(long[] positions, int length, int[] world, int state) {
        for (int i = 0; i < length; i++) {
            long p = positions[i];
            world[(int) (p >>> LOCAL_BITS) * SECTION_SIZE + (int) (p & LOCAL_MASK)] = state;
        }
    }

    /** Masked replace: only positions whose mask bit is set get written. */
    public static void maskedReplace(long[] positions, int length, long[] mask, int[] world, int state) {
        for (int i = 0; i < length; i++) {
            if (((mask[i >>> 6] >>> (i & 63)) & 1L) != 0L) {
                long p = positions[i];
                world[(int) (p >>> LOCAL_BITS) * SECTION_SIZE + (int) (p & LOCAL_MASK)] = state;
            }
        }
    }

    /** Noise brush: scatter {@code states} over {@code positions}. */
    public static void noiseBrush(long[] positions, int[] states, int length, int[] world) {
        for (int i = 0; i < length; i++) {
            long p = positions[i];
            world[(int) (p >>> LOCAL_BITS) * SECTION_SIZE + (int) (p & LOCAL_MASK)] = states[i];
        }
    }

    /**
     * RLE apply: fill each run's contiguous position range with the run's
     * state. Spike simplification: runs never cross section boundaries, so
     * packed positions stay contiguous within a run.
     */
    public static void applyRle(long[] runStarts, int[] runLengths, int[] runStates, int runCount, int[] world) {
        for (int r = 0; r < runCount; r++) {
            int state = runStates[r];
            long start = runStarts[r];
            int runLen = runLengths[r];
            for (int i = 0; i < runLen; i++) {
                long p = start + i;
                world[(int) (p >>> LOCAL_BITS) * SECTION_SIZE + (int) (p & LOCAL_MASK)] = state;
            }
        }
    }

    /** Merged output of {@link #composeSparse}. */
    public static final class Merged {
        public final long[] pos;
        public final int[] state;

        Merged(long[] pos, int[] state) {
            this.pos = pos;
            this.state = state;
        }
    }

    /**
     * Compose two sorted sparse deltas, last-write-wins on overlap.
     * Allocates the merged output — the measured cost per §18.7.
     */
    public static Merged composeSparse(long[] aPos, int[] aState, int aLen, long[] bPos, int[] bState, int bLen) {
        long[] outPos = new long[aLen + bLen];
        int[] outState = new int[aLen + bLen];
        int i = 0;
        int j = 0;
        int k = 0;
        while (i < aLen && j < bLen) {
            if (aPos[i] < bPos[j]) {
                outPos[k] = aPos[i];
                outState[k] = aState[i];
                i++;
            } else if (bPos[j] < aPos[i]) {
                outPos[k] = bPos[j];
                outState[k] = bState[j];
                j++;
            } else {
                // Overlap: B is the later patch and wins.
                outPos[k] = aPos[i];
                outState[k] = bState[j];
                i++;
                j++;
            }
            k++;
        }
        while (i < aLen) {
            outPos[k] = aPos[i];
            outState[k] = aState[i];
            i++;
            k++;
        }
        while (j < bLen) {
            outPos[k] = bPos[j];
            outState[k] = bState[j];
            j++;
            k++;
        }
        return new Merged(outPos, outState);
    }

    /**
     * Dense inverse: capture old values at every position the dense patch
     * changed (no-op slots skipped), per the inverse-patch convention.
     * Pre-allocated outputs — measures whether dense inversion can be
     * allocation-free (it can, by design).
     *
     * @return number of changed entries
     */
    public static int invertDense(int[] denseIn, int[] oldStates, int[] outOld) {
        int changed = 0;
        for (int i = 0; i < denseIn.length; i++) {
            if (oldStates[i] != denseIn[i]) {
                outOld[i] = oldStates[i];
                changed++;
            }
        }
        return changed;
    }

    /** 90° rotation about Y within each section: (x, z) -&gt; (z, 15 - x). */
    public static void rotateTransform(long[] positions, int length, long[] out) {
        for (int i = 0; i < length; i++) {
            long p = positions[i];
            int section = (int) (p >>> LOCAL_BITS);
            int local = (int) (p & LOCAL_MASK);
            int x = local & 15;
            int z = (local >>> 4) & 15;
            int y = (local >>> 8) & 15;
            out[i] = ((long) section << LOCAL_BITS) | (y << 8) | ((15 - x) << 4) | z;
        }
    }

    /** Palette remap: state ids through a mapping table (small or large palette). */
    public static void paletteRemap(int[] states, int length, int[] mapping, int[] out) {
        for (int i = 0; i < length; i++) {
            out[i] = mapping[states[i]];
        }
    }
}
