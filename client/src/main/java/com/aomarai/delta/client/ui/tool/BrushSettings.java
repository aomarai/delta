package com.aomarai.delta.client.ui.tool;

import com.aomarai.delta.client.edit.tool.BrushKind;

/**
 * Brush tool settings (M11, #232): radius, cross-section shape,
 * falloff curve, and strength. Pure data held by {@link ToolState}.
 */
public record BrushSettings(double radius, BrushKind shape, Falloff falloff,
        float strength) {

    /** How the brush's effect decays from center to edge. */
    public enum Falloff {
        LINEAR,
        SMOOTH,
        STEP
    }

    public static final BrushSettings DEFAULT =
            new BrushSettings(1.0, BrushKind.SPHERE, Falloff.LINEAR, 1.0f);

    public BrushSettings {
        if (radius < 0) {
            throw new IllegalArgumentException("radius must be >= 0: " + radius);
        }
        if (strength < 0 || strength > 1) {
            throw new IllegalArgumentException("strength must be in [0, 1]: " + strength);
        }
    }
}
