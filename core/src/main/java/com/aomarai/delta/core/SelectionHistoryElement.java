package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * One entry in the selection history (M15, #280): the previous buffer
 * plus its center and position count, captured by {@code setBufferWithHistory}
 * before a new selection replaces it. Variants mirror
 * {@link SelectionBuffer}: {@link AABB}, {@link Set}, {@link Empty}.
 */
@NullMarked
public sealed interface SelectionHistoryElement permits SelectionHistoryElement.AABB,
        SelectionHistoryElement.Set, SelectionHistoryElement.Empty {

    record AABB(SelectionBuffer.AABB buffer, long centerX, long centerY, long centerZ, long count)
            implements SelectionHistoryElement {}

    record Set(SelectionBuffer.Set buffer, long centerX, long centerY, long centerZ, long count)
            implements SelectionHistoryElement {}

    record Empty() implements SelectionHistoryElement {}

    /** Wrap a buffer into its history element, deriving center and count. */
    static SelectionHistoryElement from(SelectionBuffer buffer) {
        if (buffer instanceof SelectionBuffer.AABB aabb) {
            return new AABB(aabb, (aabb.minX() + aabb.maxX()) / 2, (aabb.minY() + aabb.maxY()) / 2,
                    (aabb.minZ() + aabb.maxZ()) / 2, aabb.count());
        }
        if (buffer instanceof SelectionBuffer.Set set) {
            return new Set(set, (set.minX() + set.maxX()) / 2, (set.minY() + set.maxY()) / 2,
                    (set.minZ() + set.maxZ()) / 2, set.count());
        }
        return new Empty();
    }
}
