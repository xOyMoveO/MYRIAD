package com.myriad.client.particle;

import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.Identifier;
import java.util.HashMap;
import java.util.Map;

/** Fenjue's HD fire and molten-ground sheets use dedicated core shaders and depth-test without occluding one another. */
public final class FlameTransparentLayer {
    public static final Identifier VERTEX_SHADER = Identifier.fromNamespaceAndPath("myriad", "core/fenjue_fire");
    public static final Identifier FIRE_FRAGMENT_SHADER = Identifier.fromNamespaceAndPath("myriad", "core/fenjue_fire");
    public static final Identifier GROUND_FRAGMENT_SHADER = Identifier.fromNamespaceAndPath("myriad", "core/fenjue_ground");
    public static final SingleQuadParticle.Layer LAYER=new SingleQuadParticle.Layer(true,TextureAtlas.LOCATION_PARTICLES,
            new Pipeline(RenderPipelines.TRANSLUCENT_PARTICLE,false));
    public static final SingleQuadParticle.Layer GROUND=new SingleQuadParticle.Layer(true,TextureAtlas.LOCATION_PARTICLES,
            new Pipeline(RenderPipelines.TRANSLUCENT_PARTICLE,true));
    private FlameTransparentLayer(){}
    private static final class Pipeline extends RenderPipeline {
        private Pipeline(RenderPipeline base,boolean ground){
            super(Identifier.fromNamespaceAndPath("myriad",ground?"pipeline/fenjue_ground":"pipeline/fenjue_translucent"),
                    shaders(base,ground),base.getShaderDefines(),base.getBindGroupLayouts(),
                    base.getColorTargetStates().toArray(com.mojang.renderpearl.api.pipeline.ColorTargetState[]::new),new DepthStencilState(base.getDepthStencilState().depthTest(),false,0,ground?2:0),
                    base.getPolygonMode(),base.isCull(),base.getVertexFormatBindings().toArray(com.mojang.renderpearl.api.vertex.VertexFormat[]::new),base.getPrimitiveTopology(),base.pushConstantSize(),base.getSortKey()+(ground?4097:4096));
        }
        private static Map<ShaderType, Identifier> shaders(RenderPipeline base, boolean ground) {
            var map = new HashMap<>(base.getShaders());
            map.put(ShaderType.VERTEX, VERTEX_SHADER);
            map.put(ShaderType.FRAGMENT, ground ? GROUND_FRAGMENT_SHADER : FIRE_FRAGMENT_SHADER);
            return Map.copyOf(map);
        }
    }
}
