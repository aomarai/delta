package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * The 18 shape kinds rasterized by {@link ShapeRasterizer} (M10, #225).
 * Parameter meanings live on {@link ShapeParameters}.
 */
@NullMarked
public enum ShapeKind {
    SPHERE,
    CYLINDER,
    SUPER_CYLINDER,
    TORUS,
    TUBE,
    CAPSULE,
    CONE,
    PYRAMID,
    DISK,
    CUBOID,
    REGULAR_POLYGON,
    DODECAHEDRON,
    ICOSAHEDRON,
    OCTAHEDRON,
    SPIRAL,
    PLANE,
    SUPERELLIPSE,
    SUPERSPHERE
}
