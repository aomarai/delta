package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Brush shapes for the painters (M10, #225, used by #234): the
 * cross-section a brush stamps at each stamp position. Each maps to a
 * {@link ShapeKind} with brush defaults; the stamp's descriptor id
 * comes from the active block.
 */
@NullMarked
public enum BrushShape {
    SPHERE(ShapeKind.SPHERE),
    CYLINDER(ShapeKind.CYLINDER),
    CUBE(ShapeKind.CUBOID),
    CONE(ShapeKind.CONE),
    PYRAMID(ShapeKind.PYRAMID),
    DISK(ShapeKind.DISK),
    SUPERELLIPSE(ShapeKind.SUPERELLIPSE);

    private final ShapeKind kind;

    BrushShape(ShapeKind kind) {
        this.kind = kind;
    }

    public ShapeKind kind() {
        return kind;
    }

    /** Stamp parameters at the center with the given radius. */
    public ShapeParameters at(long cx, long cy, long cz, double radius, int descriptorId) {
        return new ShapeParameters(kind, cx, cy, cz, radius, 0, 2, 0, 0,
                descriptorId, false);
    }
}
