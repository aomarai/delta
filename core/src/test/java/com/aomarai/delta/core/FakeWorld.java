package com.aomarai.delta.core;

import java.util.Arrays;

/**
 * Test harness implementing {@link WorldReadView}: declared read set,
 * out-of-set reads poisoned (§hard rule 5), caps enforced before access
 * (§hard rule 4). The backing store uses fixed arithmetic only (§hard
 * rule 5: deterministic, fixed-point arithmetic; no clocks, thread ids or
 * environment values inside operations).
 *
 * <p>Immutable once built (§Java language/style): the declared read set
 * is copied and never shared mutably across threads.</p>
 */
public final class FakeWorld implements WorldReadView {

    /**
     * Cap on positions per call. Origin: hostile deserialized data cap
     * applied before allocation (§hard rule 4 — bounds/caps before
     * allocation, never trust client-supplied sizes).
     */
    public static final int MAX_POSITIONS_PER_CALL = 1024;

    private final long[] declaredPositions;
    private final int[] deterministicStates;
    private final int declaredLength;
    private boolean poisoned;
    private int validReadCount;

    public FakeWorld(long[] declaredReadSet, int declaredLength) {
        // Cap and validate BEFORE allocation (§hard rule 4).
        if (declaredLength < 0 || declaredLength > MAX_POSITIONS_PER_CALL) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "declared read set exceeds cap " + MAX_POSITIONS_PER_CALL);
        }
        this.declaredLength = declaredLength;
        declaredPositions = Arrays.copyOf(declaredReadSet, declaredLength);
        deterministicStates = new int[declaredLength];
        for (int i = 0; i < declaredLength; i++) {
            deterministicStates[i] = deterministicStateId(declaredPositions[i]);
        }
    }

    /**
     * Fixed-arithmetic fold (§hard rule 5). Constant origin: deliberate
     * mixing constant chosen for deterministic cross-platform integer
     * arithmetic; Java long arithmetic is fully defined, so results are
     * identical regardless of platform or JVM.
     */
    private static int deterministicStateId(long position) {
        long folded = position * 0x9E3779B97F4A1504L;
        folded ^= folded >>> 32;
        return (int) folded;
    }

    /** Linear search over a primitive array with explicit length (§kernel style). */
    private static int indexOf(long[] array, int length, long target) {
        for (int i = 0; i < length; i++) {
            if (array[i] == target) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public void readStates(long[] packedPositions, int length, int[] out) {
        // Caps before any access or allocation (§hard rule 4).
        if (length < 0 || length > MAX_POSITIONS_PER_CALL || length > out.length) {
            throw new DeltaException(ErrorCode.E_TOO_LARGE,
                    "requested read length exceeds cap or destination size");
        }
        for (int i = 0; i < length; i++) {
            long position = packedPositions[i];
            int idx = indexOf(declaredPositions, declaredLength, position);
            if (idx >= 0) {
                out[i] = deterministicStates[idx];
                validReadCount++;
            } else {
                // Out-of-set read poisons the harness (§hard rule 5).
                poisoned = true;
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "read outside declared read set at position " + position);
            }
        }
    }

    /** True when an out-of-set read poisoned this harness instance. */
    public boolean isPoisoned() {
        return poisoned;
    }

    /** Count of successful in-set reads; deterministic counter (§hard rule 5). */
    public int validReadCount() {
        return validReadCount;
    }

    /** Explicit length of the declared read set. */
    public int declaredLength() {
        return declaredLength;
    }
}
