package com.myriad.client.render;

import com.myriad.client.LobbyVisuals;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.myriad.Myriad;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;

/**
 * Renders the deep-space midnight-navy / cyan-teal nebula sky dome inside myriad:lobby
 * using MC 26.3's native SkyRenderer RenderPass and RenderPipelines.END_SKY.
 */
public final class LobbyNebulaSky {
    public static final Identifier NEBULA_DOME_TEXTURE =
            Identifier.fromNamespaceAndPath(Myriad.MODID, "textures/environment/lobby_nebula_dome.png");

    private static final int LON_SEGMENTS = 24;
    private static final int LAT_SEGMENTS = 12;
    private static final float DOME_RADIUS = 100.0F;
    private static final int QUAD_COUNT = LON_SEGMENTS * LAT_SEGMENTS;
    private static final int INDEX_COUNT = QUAD_COUNT * 6;
    private static final int VERTEX_COLOR = 0xFFFFFFFF;

    private static GpuBuffer domeBuffer;

    private LobbyNebulaSky() {}

    /** Preloads GPU vertex/index buffers and the nebula dome texture outside any active RenderPass. */
    public static void preload() {
        ensureBuffer();
        RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).getBuffer(INDEX_COUNT);
        Minecraft.getInstance().getTextureManager().getTexture(NEBULA_DOME_TEXTURE);
    }

    public static void render(RenderPass renderPass, float partialTick) {
        GpuBuffer vertices = ensureBuffer();
        AbstractTexture texture = Minecraft.getInstance().getTextureManager().getTexture(NEBULA_DOME_TEXTURE);
        var sequential = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer indices = sequential.getBuffer(INDEX_COUNT);

        float driftRad = LobbyVisuals.nebulaDriftRadians(partialTick);
        Matrix4f modelView = RenderSystem.getModelViewMatrixCopy();
        modelView.rotateY(driftRad);
        modelView.rotateZ(0.14F);
        GpuBufferSlice dynamicTransform = RenderSystem.getDynamicUniforms().writeTransform(modelView);

        renderPass.pushDebugGroup(() -> "Myriad Lobby Nebula Dome");
        renderPass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.END_SKY));
        RenderSystem.bindDefaultUniforms(renderPass);
        renderPass.setUniform("DynamicTransforms", dynamicTransform);
        renderPass.setUniform("Sampler0", texture.getTextureView(), texture.getSampler());
        renderPass.setVertexBuffer(0, vertices.slice());
        renderPass.setIndexBuffer(indices, sequential.type());
        renderPass.drawIndexed(INDEX_COUNT, 1, 0, 0, 0);
        renderPass.popDebugGroup();
    }

    public static void close() {
        if (domeBuffer != null) {
            domeBuffer.close();
            domeBuffer = null;
        }
    }

    private static GpuBuffer ensureBuffer() {
        if (domeBuffer != null) {
            return domeBuffer;
        }
        int vertexCount = QUAD_COUNT * 4;
        try (ByteBufferBuilder allocator = ByteBufferBuilder.exactlySized(
                vertexCount * DefaultVertexFormat.POSITION_TEX_COLOR.getVertexSize())) {
            BufferBuilder builder = new BufferBuilder(
                    allocator, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
            for (int row = 0; row < LAT_SEGMENTS; row++) {
                float v0 = (float) row / LAT_SEGMENTS;
                float v1 = (float) (row + 1) / LAT_SEGMENTS;
                double lat0 = (0.5 - v0) * Math.PI;
                double lat1 = (0.5 - v1) * Math.PI;
                float cos0 = (float) Math.cos(lat0);
                float sin0 = (float) Math.sin(lat0);
                float cos1 = (float) Math.cos(lat1);
                float sin1 = (float) Math.sin(lat1);

                for (int col = 0; col < LON_SEGMENTS; col++) {
                    float u0 = (float) col / LON_SEGMENTS;
                    float u1 = (float) (col + 1) / LON_SEGMENTS;
                    double lon0 = u0 * Math.TAU;
                    double lon1 = u1 * Math.TAU;
                    float cLon0 = (float) Math.cos(lon0);
                    float sLon0 = (float) Math.sin(lon0);
                    float cLon1 = (float) Math.cos(lon1);
                    float sLon1 = (float) Math.sin(lon1);

                    // Winding order p00 -> p10 -> p11 -> p01 faces strictly INWARD toward camera at origin.
                    builder.addVertex(DOME_RADIUS * cos0 * cLon0, DOME_RADIUS * sin0, DOME_RADIUS * cos0 * sLon0)
                            .setUv(u0, v0).setColor(VERTEX_COLOR);
                    builder.addVertex(DOME_RADIUS * cos1 * cLon0, DOME_RADIUS * sin1, DOME_RADIUS * cos1 * sLon0)
                            .setUv(u0, v1).setColor(VERTEX_COLOR);
                    builder.addVertex(DOME_RADIUS * cos1 * cLon1, DOME_RADIUS * sin1, DOME_RADIUS * cos1 * sLon1)
                            .setUv(u1, v1).setColor(VERTEX_COLOR);
                    builder.addVertex(DOME_RADIUS * cos0 * cLon1, DOME_RADIUS * sin0, DOME_RADIUS * cos0 * sLon1)
                            .setUv(u1, v0).setColor(VERTEX_COLOR);
                }
            }
            try (MeshData mesh = builder.buildOrThrow()) {
                domeBuffer = RenderSystem.getDevice().createBuffer(
                        () -> "Myriad Lobby Nebula Dome vertex buffer",
                        32,
                        mesh.vertexBuffer());
            }
        }
        return domeBuffer;
    }
}
