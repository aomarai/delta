package com.aomarai.delta.client.ui.imgui;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.OptionalInt;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.NullMarked;

/**
 * Submits ImGui triangles through vanilla render passes (M11, #228):
 * builds a {@code POSITION_TEX_COLOR} buffer, uploads it, and draws
 * it in a {@link RenderPass} against the main render target with the
 * vanilla GUI shader. No third-party GL backend — the only external
 * dependency is the ImGui state machine itself.
 */
@NullMarked
public final class ImguiRenderer {

    private static final RenderPipeline PIPELINE = RenderPipeline.builder()
            .withLocation("delta/imgui")
            .withVertexShader("core/gui")
            .withFragmentShader("core/gui")
            .withSampler("DiffuseSampler")
            .withUniform("ModelViewMat", UniformType.UNIFORM_BUFFER)
            .withUniform("ProjectionMat", UniformType.UNIFORM_BUFFER)
            .withUniform("ColorModulator", UniformType.UNIFORM_BUFFER)
            .withUniform("FogColor", UniformType.UNIFORM_BUFFER)
            .withUniform("FogShape", UniformType.UNIFORM_BUFFER)
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
            .withCull(false)
            .withBlend(com.mojang.blaze3d.pipeline.BlendFunction.TRANSLUCENT)
            .build();

    private GpuBuffer modelViewBuffer;
    private GpuTextureView fontTextureView;
    private GpuSampler sampler;

    /** Upload the font atlas texture once. */
    public void uploadFontAtlas(ByteBuffer rgba, int width, int height) {
        GpuDevice device = RenderSystem.getDevice();
        var texture = device.createTexture(() -> "delta-imgui-font", 0,
                com.mojang.blaze3d.textures.TextureFormat.RGBA8, width, height, 1, 1);
        device.createCommandEncoder().writeToTexture(texture, rgba,
                com.mojang.blaze3d.platform.NativeImage.Format.RGBA,
                width, height, 0, 0, width, height);
        fontTextureView = device.createTextureView(texture);
        sampler = device.createSampler(
                com.mojang.blaze3d.textures.AddressMode.CLAMP_TO_EDGE,
                com.mojang.blaze3d.textures.AddressMode.CLAMP_TO_EDGE,
                com.mojang.blaze3d.textures.FilterMode.LINEAR,
                com.mojang.blaze3d.textures.FilterMode.LINEAR, 1, java.util.OptionalDouble.empty());
    }

    /** Draw one batch of triangles. */
    public void draw(List<ImguiTriangle> triangles) {
        if (triangles.isEmpty() || fontTextureView == null) {
            return;
        }
        BufferBuilder builder = Tesselator.getInstance()
                .begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_TEX_COLOR);
        for (ImguiTriangle triangle : triangles) {
            addVertex(builder, triangle.a());
            addVertex(builder, triangle.b());
            addVertex(builder, triangle.c());
        }
        try (MeshData mesh = builder.buildOrThrow()) {
            GpuBuffer vertexBuffer = DefaultVertexFormat.POSITION_TEX_COLOR
                    .uploadImmediateVertexBuffer(mesh.vertexBuffer());
            try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
                    .createRenderPass(() -> "delta-imgui",
                            Minecraft.getInstance().getMainRenderTarget().getColorTextureView(),
                            OptionalInt.empty())) {
                pass.setPipeline(PIPELINE);
                pass.bindTexture("DiffuseSampler", fontTextureView, sampler);
                pass.setUniform("ModelViewMat", identityBuffer());
                pass.setUniform("ProjectionMat", RenderSystem.getProjectionMatrixBuffer());
                pass.setVertexBuffer(0, vertexBuffer);
                pass.drawIndexed(0, 0, mesh.vertexBuffer().remaining() / 16, 0);
            } finally {
                vertexBuffer.close();
            }
        }
    }

    private static void addVertex(BufferBuilder builder, ImguiVertex vertex) {
        builder.addVertex(vertex.x(), vertex.y(), 0.0f);
        builder.setUv(vertex.u(), vertex.v());
        builder.setColor(vertex.colorArgb());
    }

    /** Identity MAT4 buffer, created lazily. */
    private GpuBufferSlice identityBuffer() {
        if (modelViewBuffer == null) {
            GpuDevice device = RenderSystem.getDevice();
            modelViewBuffer = device.createBuffer(() -> "delta-imgui-modelview",
                    GpuBuffer.USAGE_UNIFORM, 64L);
            ByteBuffer identity = ByteBuffer.allocate(64);
            identity.order(java.nio.ByteOrder.LITTLE_ENDIAN);
            float[] matrix = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
            for (float value : matrix) {
                identity.putFloat(value);
            }
            identity.flip();
            device.createCommandEncoder().writeToBuffer(modelViewBuffer.slice(0, 64), identity);
        }
        return modelViewBuffer.slice(0, 64);
    }
}
