package com.myriad.client.particle;

import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;

import static com.mojang.renderpearl.api.pipeline.BlendFactor.*;

/** Soft additive light still depth-tests against terrain and entities. */
final class CenduGlowLayer {
    static final SingleQuadParticle.Layer LAYER = new SingleQuadParticle.Layer(true,
            TextureAtlas.LOCATION_PARTICLES, new Pipeline(RenderPipelines.TRANSLUCENT_PARTICLE),
            SingleQuadParticle.Layer.TRANSLUCENT.oitPipelineSet());

    private CenduGlowLayer() {}

    private static final class Pipeline extends RenderPipeline {
        private Pipeline(RenderPipeline base) {
            super(Identifier.fromNamespaceAndPath("myriad", "pipeline/cendu_glow"),
                    shaders(base), base.getShaderDefines(), base.getBindGroupLayouts(),
                    new ColorTargetState[]{new ColorTargetState(new BlendFunction(ONE, ONE, ZERO, ONE))},
                    new DepthStencilState(base.getDepthStencilState().depthTest(), false, 0, 0),
                    base.getPolygonMode(), base.isCull(), base.getVertexFormatBindings().toArray(VertexFormat[]::new),
                    base.getPrimitiveTopology(), base.pushConstantSize(), base.getSortKey() + 4098);
        }

        private static Map<ShaderType, Identifier> shaders(RenderPipeline base) {
            var shaders = new HashMap<>(base.getShaders());
            shaders.put(ShaderType.FRAGMENT, Identifier.fromNamespaceAndPath("myriad", "core/cendu_glow"));
            return Map.copyOf(shaders);
        }
    }
}
