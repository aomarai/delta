package com.aomarai.delta.client.preview;

/**
 * One section's finished ghost mesh (§5.2 steps 3–4: per-section worker
 * meshing, render-thread upload, cached per section) — immutable, so
 * handing it from the mesh worker to the render thread is safe without
 * synchronization. Pure data: vertices are ABSOLUTE world coordinates as
 * floats in xyz triples (4 floats per quad vertex); the renderer feeds
 * them through the model-view matrix.
 *
 * <p>Coordinate note: float is exact to 2^24 (~16.7M blocks) — block
 * positions beyond that quantize cosmetically (sub-block jitter at the
 * world border). Typical build ranges stay far inside the exact window.</p>
 *
 * <p>Modded-block shapes: v1 meshing is cube-face tinted geometry (§5.4
 * fallback — "simple line and quad rendering"); the upgrade path for real
 * block models is documented on {@link GhostRenderer}.</p>
 *
 * @param sx section X coordinate ({@code x >> 4})
 * @param sy section Y coordinate
 * @param sz section Z coordinate
 * @param level the degradation level the mesh was built at (§5.2)
 * @param vertices absolute world-coordinate xyz triples
 * @param colorArgb packed ARGB tint for the whole mesh (§5.4 single
 *     color tint plus alpha) — the light checkerboard tone when pattern
 *     mode is on (§26.2 {@code preview.pattern_mode})
 * @param vertexColors per-vertex packed ARGB for the pattern-mode
 *     checkerboard (the AGENTS L192 non-color cue, #117 item 3): one
 *     entry per vertex triple; NULL when pattern mode is off and the
 *     whole mesh draws {@link #colorArgb}
 * @param quadCount quads in the mesh (vertex-cap accounting, §26.4;
 *     pattern-mode meshes count checkerboard cells)
 * @param buildNanos measured worker build time for this section (§26.4
 *     "preview mesh time"; profiling hook for #110)
 */
public record SectionMesh(int sx, int sy, int sz, DegradationLevel level,
        float[] vertices, int colorArgb, int[] vertexColors, int quadCount,
        long buildNanos) {

    public SectionMesh {
        // Defensive copy — the record is immutable across the thread handoff.
        vertices = vertices.clone();
        vertexColors = vertexColors == null ? null : vertexColors.clone();
    }

    /** Rough heap footprint for the memory-budget accounting (§5.4). */
    public long approxBytes() {
        return (long) vertices.length * Float.BYTES
                + (vertexColors == null ? 0L
                        : (long) vertexColors.length * Integer.BYTES)
                + 64L;
    }
}
