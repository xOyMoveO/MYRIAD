package com.myriad.client;

import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.myriad.client.particle.FlameTransparentLayer;
import net.minecraft.client.renderer.RenderPipelines;

/** The original pipeline assertions require Minecraft's physical client classes. */
public final class FlamePipelineClientChecks {
    public static void verify(ClientAssertions h) {
        com.myriad.client.particle.FlameGridChecks.verify(h);
        var base=RenderPipelines.TRANSLUCENT_PARTICLE;var flame=FlameTransparentLayer.LAYER.pipeline();
        h.assertTrue(base.getDepthStencilState().writeDepth()&&!flame.getDepthStencilState().writeDepth(),"Only Fenjue's layered sheets stop writing depth; vanilla pipeline stays unchanged");
        h.assertTrue(flame.getDepthStencilState().depthTest()==base.getDepthStencilState().depthTest(),"Depth testing is retained: fire never becomes an x-ray overlay through terrain");
        var ground=FlameTransparentLayer.GROUND.pipeline();
        h.assertTrue(!ground.getDepthStencilState().writeDepth()&&ground.getDepthStencilState().depthTest()==base.getDepthStencilState().depthTest()
                &&ground.getDepthStencilState().depthBiasConstant()>0&&flame.getDepthStencilState().depthBiasConstant()==0,
                "Only ground decals receive a positive reverse-Z raster bias against terrain; vertical fire keeps its original depth");
        h.assertTrue(FlameTransparentLayer.VERTEX_SHADER.equals(flame.getShaders().get(ShaderType.VERTEX))
                &&FlameTransparentLayer.FIRE_FRAGMENT_SHADER.equals(flame.getShaders().get(ShaderType.FRAGMENT))
                &&FlameTransparentLayer.VERTEX_SHADER.equals(ground.getShaders().get(ShaderType.VERTEX))
                &&FlameTransparentLayer.GROUND_FRAGMENT_SHADER.equals(ground.getShaders().get(ShaderType.FRAGMENT)),
                "Fenjue vertical fire and molten ground decals use dedicated core GLSL shaders");
        h.assertTrue(flame.getBindGroupLayouts().equals(base.getBindGroupLayouts())&&flame.getShaderDefines().equals(base.getShaderDefines())
                &&flame.getVertexFormatBindings().equals(base.getVertexFormatBindings())
                &&flame.getColorTargetStates().equals(base.getColorTargetStates())&&flame.isCull()==base.isCull()
                &&ground.getBindGroupLayouts().equals(base.getBindGroupLayouts())&&ground.getColorTargetStates().equals(base.getColorTargetStates()),
                "Native atlas/layout/blending/culling are preserved alongside custom fire shaders");
    }
}
