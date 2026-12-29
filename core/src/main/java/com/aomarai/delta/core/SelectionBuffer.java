package com.aomarai.delta.core;

import java.util.BitSet;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

/**
 * A selection buffer (M15, #280): the three shapes a selection can take.
 * {@link AABB} is the bounding-box fast path (membership is a range
 * test); {@link Set} is the general explicit-set path over a bounded
 * box; {@link Empty} is the no-selection sentinel. {@link #optimize()}
 * promotes a {@link Set} to {@link AABB} when the set fills its bounding
 * box exactly, so tools dispatch on the cheap path whenever possible.
 * {@link #constrainSelection(long, long, long, long, long, long)}
 * clamps against server-imposed bounds (#241 restrictions).
 */
@NullMarked
public sealed interface SelectionBuffer permits SelectionBuffer.AABB, SelectionBuffer.Set, SelectionBuffer.Empty {

    /** Bounding box: min/max inclusive. */
    record AABB(long minX, long minY, long minZ, long maxX, long maxY, long maxZ) implements SelectionBuffer {
        public AABB {
            if (maxX < minX || maxY < minY || maxZ < minZ) {
                throw new IllegalArgumentException("empty AABB bounds");
            }
        }

        @Override
        public boolean contains(long x, long y, long z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }

        @Override
        public long count() {
            return (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        }

        @Override
        public SelectionBuffer optimize() {
            return this;
        }

        @Override
        public SelectionBuffer constrainSelection(long bMinX, long bMinY, long bMinZ, long bMaxX, long bMaxY,
                long bMaxZ) {
            long loX = Math.max(minX, bMinX);
            long loY = Math.max(minY, bMinY);
            long loZ = Math.max(minZ, bMinZ);
            long hiX = Math.min(maxX, bMaxX);
            long hiY = Math.min(maxY, bMaxY);
            long hiZ = Math.min(maxZ, bMaxZ);
            if (hiX < loX || hiY < loY || hiZ < loZ) {
                return Empty.INSTANCE;
            }
            return new AABB(loX, loY, loZ, hiX, hiY, hiZ);
        }
    }

    /** Explicit membership set over a bounded box. */
    record Set(long minX, long minY, long minZ, long maxX, long maxY, long maxZ, BitSet members)
            implements SelectionBuffer {
        public Set {
            Objects.requireNonNull(members, "members");
            if (maxX < minX || maxY < minY || maxZ < minZ) {
                throw new IllegalArgumentException("empty Set bounds");
            }
            long volume = (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
            if (volume > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("Set volume exceeds BitSet capacity");
            }
        }

        @Override
        public boolean contains(long x, long y, long z) {
            if (x < minX || x > maxX || y < minY || y > maxY || z < minZ || z > maxZ) {
                return false;
            }
            return members.get(index(x, y, z));
        }

        @Override
        public long count() {
            return members.cardinality();
        }

        @Override
        public SelectionBuffer optimize() {
            long volume = (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
            if (members.cardinality() == volume) {
                return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
            }
            return this;
        }

        @Override
        public SelectionBuffer constrainSelection(long bMinX, long bMinY, long bMinZ, long bMaxX, long bMaxY,
                long bMaxZ) {
            long loX = Math.max(minX, bMinX);
            long loY = Math.max(minY, bMinY);
            long loZ = Math.max(minZ, bMinZ);
            long hiX = Math.min(maxX, bMaxX);
            long hiY = Math.min(maxY, bMaxY);
            long hiZ = Math.min(maxZ, bMaxZ);
            if (hiX < loX || hiY < loY || hiZ < loZ) {
                return Empty.INSTANCE;
            }
            BitSet trimmed = new BitSet(members.length());
            for (int i = members.nextSetBit(0); i >= 0; i = members.nextSetBit(i + 1)) {
                long[] pos = decode(i);
                if (pos[0] >= loX && pos[0] <= hiX && pos[1] >= loY && pos[1] <= hiY && pos[2] >= loZ
                        && pos[2] <= hiZ) {
                    trimmed.set(i);
                }
            }
            return new Set(loX, loY, loZ, hiX, hiY, hiZ, trimmed);
        }

        private int index(long x, long y, long z) {
            return (int) (((y - minY) * (maxZ - minZ + 1) + (z - minZ)) * (maxX - minX + 1) + (x - minX));
        }

        private long[] decode(int index) {
            long spanX = maxX - minX + 1;
            long spanZ = maxZ - minZ + 1;
            long x = index % spanX;
            long rest = index / spanX;
            long z = rest % spanZ;
            long y = rest / spanZ;
            return new long[]{minX + x, minY + y, minZ + z};
        }
    }

    /** No selection. */
    enum Empty implements SelectionBuffer {
        INSTANCE;

        @Override
        public boolean contains(long x, long y, long z) {
            return false;
        }

        @Override
        public long count() {
            return 0;
        }

        @Override
        public SelectionBuffer optimize() {
            return this;
        }

        @Override
        public SelectionBuffer constrainSelection(long bMinX, long bMinY, long bMinZ, long bMaxX, long bMaxY,
                long bMaxZ) {
            return this;
        }
    }

    boolean contains(long x, long y, long z);

    long count();

    /** Promote to the cheapest equivalent representation. */
    SelectionBuffer optimize();

    /** Clamp to server-imposed bounds; empty when disjoint. */
    SelectionBuffer constrainSelection(long bMinX, long bMinY, long bMinZ, long bMaxX, long bMaxY, long bMaxZ);
}
