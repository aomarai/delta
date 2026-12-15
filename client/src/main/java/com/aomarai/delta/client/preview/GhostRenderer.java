package com.aomarai.delta.client.preview;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import org.joml.Matrix4f;

/**
 * Render-thread binding for the cached ghost meshes (§5.2 steps 3–4:
 * "uploaded on the render thread, cached per section"; §5.4's v1
 * "simple line and quad rendering" fallback path IS the v1 primary).
 *
 * <p>Quads draw through the game's own debug-quad pipeline
 * ({@link RenderTypes#debugQuads()} — untextured, unlit, translucent):
 * one transient {@link ByteBufferBuilder} per draw (auto-growing), an
 * immediate {@link MultiBufferSource}, and 4 vertices per quad with the
 * packed ARGB tint (§5.4 keeps the ghost simple: single color tint plus
 * alpha). Pattern mode (§26.2 {@code preview.pattern_mode}; AGENTS L192
 * CVD accessibility, #117 item 3) swaps in per-vertex checkerboard tones
 * from {@link SectionMesh#vertexColors()} — the draw path itself does
 * not change. No custom {@code RenderType}, no manual GL state, no GPU
 * buffer plumbing — {@code WorldBorderRenderer}'s per-section GPU
 * buffers are the documented later optimization when profiling (§26.4,
 * #110) shows the immediate path is the frame-time bottleneck.</p>
 *
 * <p>Modded block models (§5.2 step 3's "the game's block-model baking",
 * §5.4 compatibility matrix): v1 meshes ghost geometry as cube-face
 * tinted quads — correct silhouette and footprint for any block that
 * fills its cube cell, but NOT modded non-cube shapes (fences, stairs,
 * custom {@code VoxelShape}s). Documented upgrade path: bake real
 * {@code BakedQuad}s from the section's block models and hand them to
 * {@link VertexConsumer#putBulkData(com.mojang.blaze3d.vertex.PoseStack.Pose,
 * com.mojang.blaze3d.vertex.BakedQuad, float, float, float, float, int, int)}
 * on the render thread, keyed per {@code BlockDescriptor}; shapes without
 * a baked model stay on this simple quad path (§5.4 fallback). Out of
 * scope for v1 — #106's acceptance asks for the path DOCUMENTED with the
 * fallback, which this is.</p>
 *
 * <p>Threading: render thread only (client thread in singleplayer's
 * integrated render). Vertices are absolute world coordinates
 * ({@link SectionMesh}); the model-view matrix carries the camera.</p>
 */
public final class GhostRenderer {

    private GhostRenderer() {}

    /**
     * Draws every mesh in iteration order through the debug quad
     * pipeline. Caller guards the empty case — no transient buffer is
     * allocated when there is nothing to draw.
     */
    public static void draw(Iterable<SectionMesh> meshes, Matrix4f modelView) {
        ByteBufferBuilder buffer = new ByteBufferBuilder(RenderType.TRANSIENT_BUFFER_SIZE);
        try {
            MultiBufferSource.BufferSource bufferSource = MultiBufferSource.immediate(buffer);
            VertexConsumer consumer = bufferSource.getBuffer(RenderTypes.debugQuads());
            for (SectionMesh mesh : meshes) {
                float[] vertices = mesh.vertices();
                int argb = mesh.colorArgb();
                int[] colors = mesh.vertexColors();
                if (colors == null) {
                    for (int v = 0; v + 2 < vertices.length; v += 3) {
                        consumer.addVertex(modelView, vertices[v], vertices[v + 1], vertices[v + 2]);
                        consumer.setColor(argb);
                    }
                } else {
                    // Pattern mode: one branch outside the loop, per-vertex
                    // tones from the worker's deterministic expansion
                    // (AGENTS L74: no allocation on the draw path).
                    int vi = 0;
                    for (int v = 0; v + 2 < vertices.length; v += 3, vi++) {
                        consumer.addVertex(modelView, vertices[v], vertices[v + 1], vertices[v + 2]);
                        consumer.setColor(colors[vi]);
                    }
                }
            }
            bufferSource.endBatch();
        } finally {
            buffer.close();
        }
    }
}
