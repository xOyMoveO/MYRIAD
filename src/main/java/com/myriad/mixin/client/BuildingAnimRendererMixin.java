package com.myriad.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.render.BuildingAnimRenderState;
import com.myriad.client.render.BuildingAnimations;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.DisplayRenderer;
import net.minecraft.client.renderer.entity.state.ItemDisplayEntityRenderState;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Renders layered animated parts (floating prisms, rotating astrolabe rings, wings, guard gems) on MYRIAD buildings. */
@Mixin(DisplayRenderer.ItemDisplayRenderer.class)
public final class BuildingAnimRendererMixin {
    @Shadow
    @Final
    private ItemModelResolver itemModelResolver;

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Display$ItemDisplay;Lnet/minecraft/client/renderer/entity/state/ItemDisplayEntityRenderState;F)V",
            at = @At("TAIL"))
    private void myriad$extractBuildingAnim(Display.ItemDisplay entity, ItemDisplayEntityRenderState state,
            float partialTick, CallbackInfo ci) {
        if (state instanceof BuildingAnimRenderState animState) {
            BuildingAnimations.extract(entity, this.itemModelResolver, state.item, animState, partialTick);
        }
    }

    @Inject(method = "submitInner(Lnet/minecraft/client/renderer/entity/state/ItemDisplayEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;IF)V",
            at = @At("TAIL"))
    private void myriad$submitBuildingAnim(ItemDisplayEntityRenderState state, PoseStack poseStack,
            SubmitNodeCollector collector, int packedLight, float interpolationProgress, CallbackInfo ci) {
        if (state instanceof BuildingAnimRenderState animState && animState.myriad$buildingKind() != null) {
            BuildingAnimations.submitDynamicLayers(animState, poseStack, collector, packedLight, state.outlineColor);
        }
    }
}
