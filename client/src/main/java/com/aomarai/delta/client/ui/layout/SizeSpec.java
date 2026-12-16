package com.aomarai.delta.client.ui.layout;

/**
 * How a child claims main-axis space inside a {@link LayoutNode}
 * (§32.15 "flexbox-like rows and columns with gap, grow and shrink, min
 * and max sizes"). Immutable value; pure.
 *
 * <ul>
 *   <li>{@link Mode#FIXED} — exact pixel size, never grown or shrunk;</li>
 *   <li>{@link Mode#AUTO} — content size from the engine's
 *       {@link SizeMeasurer}, clamped to {@code [minPx, maxPx]};</li>
 *   <li>{@link Mode#GROW} — starts at {@code minPx} and absorbs leftover
 *       main-axis space in proportion to {@code grow} (largest-remainder
 *       rounding, so results are identical on every platform).</li>
 * </ul>
 */
public record SizeSpec(Mode mode, int fixedPx, double grow, int minPx, int maxPx) {

    public enum Mode { FIXED, AUTO, GROW }

    public SizeSpec {
        if (mode == null) {
            throw new IllegalArgumentException("mode");
        }
        switch (mode) {
            case FIXED -> {
                if (fixedPx < 0) {
                    throw new IllegalArgumentException("FIXED size must be >= 0");
                }
            }
            case AUTO -> {
                if (minPx < 0 || maxPx < minPx) {
                    throw new IllegalArgumentException("AUTO bounds invalid: "
                            + minPx + ".." + maxPx);
                }
            }
            case GROW -> {
                if (!(grow > 0.0)) {
                    throw new IllegalArgumentException("GROW weight must be > 0");
                }
                if (minPx < 0 || maxPx < minPx) {
                    throw new IllegalArgumentException("GROW bounds invalid: "
                            + minPx + ".." + maxPx);
                }
            }
            default -> throw new IllegalArgumentException("unknown mode " + mode);
        }
    }

    /** Exact pixel size. */
    public static SizeSpec fixed(int px) {
        return new SizeSpec(Mode.FIXED, px, 0.0, px, px);
    }

    /** Content-sized within {@code [minPx, maxPx]}. */
    public static SizeSpec auto(int minPx, int maxPx) {
        return new SizeSpec(Mode.AUTO, 0, 0.0, minPx, maxPx);
    }

    /** Flexible within {@code [minPx, maxPx]}, absorbing leftover space. */
    public static SizeSpec grow(double weight, int minPx, int maxPx) {
        return new SizeSpec(Mode.GROW, 0, weight, minPx, maxPx);
    }
}
