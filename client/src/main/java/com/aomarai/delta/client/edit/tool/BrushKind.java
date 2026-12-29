package com.aomarai.delta.client.edit.tool;

import org.jspecify.annotations.NullMarked;

/** Brush cross-section kinds for the brush tool (M10, #227). */
@NullMarked
public enum BrushKind {
    SPHERE,
    BOX,
    CYLINDER,
    CONE,
    PYRAMID,
    LINE,
    DIAMOND
}
