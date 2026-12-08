package com.myriad.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.client.render.LobbyAstrolabeRenderState;
import com.myriad.client.LobbyVisuals;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.DisplayRenderer;
import net.minecraft.client.renderer.entity.state.ItemDisplayEntityRenderState;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Applies smooth client-side rotation and hover bob to the central lobby astrolabe ItemDisplay. */
@Mixin(DisplayRenderer.ItemDisplayRenderer.class)
public final class LobbyAstrolabeRendererMixin {
    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Display$ItemDisplay;Lnet/minecraft/client/renderer/entity/state/ItemDisplayEntityRenderState;F)V",
            at = @At("TAIL"))
    private void myriad$tagLobbyAstrolabe(Display.ItemDisplay entity, ItemDisplayEntityRenderState state,
            float partialTick, CallbackInfo ci) {
        if (state instanceof LobbyAstrolabeRenderState flagged) {
            flagged.myriad$setLobbyAstrolabe(LobbyVisuals.isLobbyAstrolabe(entity));
            flagged.myriad$setPartialTick(partialTick);
        }
    }

    @Inject(method = "submitInner(Lnet/minecraft/client/renderer/entity/state/ItemDisplayEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;IF)V",
            at = @At("HEAD"))
    private void myriad$animateLobbyAstrolabe(ItemDisplayEntityRenderState state, PoseStack poseStack,
            SubmitNodeCollector collector, int packedLight, float interpolationProgress, CallbackInfo ci) {
        if (state instanceof LobbyAstrolabeRenderState flagged && flagged.myriad$isLobbyAstrolabe()) {
            float pt = flagged.myriad$partialTick();
            float bob = LobbyVisuals.astrolabeBobLocalOffset(pt);
            if (bob != 0.0F) {
                poseStack.translate(0.0F, bob, 0.0F);
            }
            poseStack.rotate(Axis.YP, LobbyVisuals.astrolabeYawRadians(pt));
        }
    }
}
