package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * The world axis a shape's height / extrusion runs along (§3.3): X, Y or
 * Z. Serialized as the ordinal varint (0, 1, 2); new constants must be
 * appended, never inserted (§20.11).
 */
@NullMarked
public enum SelectionAxis {
    X,
    Y,
    Z;

    /** The axis at the given serialized ordinal. */
    public static SelectionAxis fromOrdinal(int ordinal) {
        return switch (ordinal) {
            case 0 -> X;
            case 1 -> Y;
            case 2 -> Z;
            default -> throw new DeltaException(ErrorCode.E_MALFORMED,
                    "unknown selection axis: " + ordinal);
        };
    }
}
