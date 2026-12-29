package com.aomarai.delta.core;

import java.util.List;
import java.util.function.Predicate;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Masks (M14, #244): element trees — combinators (AND/OR/NOT),
 * coordinate tests, block conditions, world tests, and scripted
 * elements (via {@link Expression}). A mask tests whether a
 * position participates in an operation. {@link MaskOptimizer}
 * constant-folds trees; {@link MaskState} holds the global mask.
 */
@NullMarked
public sealed interface Mask {

    boolean test(int x, int y, int z, String blockId);

    /** Constant true. */
    record Always() implements Mask {
        @Override public boolean test(int x, int y, int z, String blockId) {
            return true;
        }
    }

    /** Constant false. */
    record Never() implements Mask {
        @Override public boolean test(int x, int y, int z, String blockId) {
            return false;
        }
    }

    /** All children must pass. */
    record And(List<Mask> children) implements Mask {
        @Override public boolean test(int x, int y, int z, String blockId) {
            for (Mask child : children) {
                if (!child.test(x, y, z, blockId)) {
                    return false;
                }
            }
            return true;
        }
    }

    /** Any child must pass. */
    record Or(List<Mask> children) implements Mask {
        @Override public boolean test(int x, int y, int z, String blockId) {
            for (Mask child : children) {
                if (child.test(x, y, z, blockId)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Negate the child. */
    record Not(Mask child) implements Mask {
        @Override public boolean test(int x, int y, int z, String blockId) {
            return !child.test(x, y, z, blockId);
        }
    }

    /** Coordinate test: a predicate over the position. */
    record Coordinate(Predicate<int[]> predicate) implements Mask {
        @Override public boolean test(int x, int y, int z, String blockId) {
            return predicate.test(new int[]{x, y, z});
        }
    }

    /** Block condition: the block id must equal {@code id}. */
    record Block(String id) implements Mask {
        @Override public boolean test(int x, int y, int z, String blockId) {
            return id.equals(blockId);
        }
    }

    /** World test: a predicate over the position (e.g. height). */
    record World(Predicate<int[]> predicate) implements Mask {
        @Override public boolean test(int x, int y, int z, String blockId) {
            return predicate.test(new int[]{x, y, z});
        }
    }

    /** Scripted element: the expression evaluates above 0.5. */
    record Scripted(Expression expression) implements Mask {
        @Override public boolean test(int x, int y, int z, String blockId) {
            double v = expression.evaluate(new Expression.Context(x, y, z, 0, 0));
            return v > 0.5;
        }
    }

    /** Constant-fold a mask tree. */
    static Mask optimize(Mask mask) {
        if (mask instanceof And and) {
            List<Mask> folded = new java.util.ArrayList<>();
            for (Mask child : and.children()) {
                Mask optimized = optimize(child);
                if (optimized instanceof Never) {
                    return new Never();
                }
                if (!(optimized instanceof Always)) {
                    folded.add(optimized);
                }
            }
            if (folded.isEmpty()) {
                return new Always();
            }
            if (folded.size() == 1) {
                return folded.get(0);
            }
            return new And(List.copyOf(folded));
        }
        if (mask instanceof Or or) {
            List<Mask> folded = new java.util.ArrayList<>();
            for (Mask child : or.children()) {
                Mask optimized = optimize(child);
                if (optimized instanceof Always) {
                    return new Always();
                }
                if (!(optimized instanceof Never)) {
                    folded.add(optimized);
                }
            }
            if (folded.isEmpty()) {
                return new Never();
            }
            if (folded.size() == 1) {
                return folded.get(0);
            }
            return new Or(List.copyOf(folded));
        }
        if (mask instanceof Not not) {
            Mask child = optimize(not.child());
            if (child instanceof Always) {
                return new Never();
            }
            if (child instanceof Never) {
                return new Always();
            }
            return new Not(child);
        }
        return mask;
    }

    /** Global mask state: the active mask (null = none). */
    final class MaskState {
        private @Nullable Mask active;

        public void set(Mask mask) {
            this.active = mask == null ? null : optimize(mask);
        }

        public @Nullable Mask active() {
            return active;
        }

        public boolean test(int x, int y, int z, String blockId) {
            return active == null || active.test(x, y, z, blockId);
        }
    }
}
