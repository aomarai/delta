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
public sealed interface Mask
        permits Mask.Always, Mask.Never, Mask.And, Mask.Or, Mask.Not, Mask.Coordinate, Mask.Block,
        Mask.World, Mask.Scripted, Mask.Offset, Mask.Angle, Mask.Near, Mask.BlockCondition {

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

    /** Offset: test the child at the position shifted by (dx, dy, dz). */
    record Offset(Mask child, int dx, int dy, int dz) implements Mask {
        @Override public boolean test(int x, int y, int z, String blockId) {
            return child.test(x + dx, y + dy, z + dz, blockId);
        }
    }

    /** Angle test: the position's angle around Y must equal {@code degrees}. */
    record Angle(int degrees) implements Mask {
        @Override public boolean test(int x, int y, int z, String blockId) {
            double angle = Math.toDegrees(Math.atan2(z, x));
            return Math.abs(angle - degrees) < 0.5;
        }
    }

    /** Near test: the position must be within {@code radius} of the origin. */
    record Near(int radius) implements Mask {
        @Override public boolean test(int x, int y, int z, String blockId) {
            return (long) x * x + (long) y * y + (long) z * z <= (long) radius * radius;
        }
    }

    /** Block condition: the block id must be in {@code ids} (negate when {@code negated}). */
    record BlockCondition(List<String> ids, boolean negated) implements Mask {
        @Override public boolean test(int x, int y, int z, String blockId) {
            boolean found = ids.contains(blockId);
            return negated ? !found : found;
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
