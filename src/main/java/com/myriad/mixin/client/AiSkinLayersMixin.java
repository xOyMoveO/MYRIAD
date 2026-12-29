package com.myriad.mixin.client;

import com.myriad.client.render.AiHeroSkins;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.Avatar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AvatarRenderer.class)
abstract class AiSkinLayersMixin {
    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V",
            at = @At("TAIL"))
    private void myriad$aiOuterLayers(Avatar actor, AvatarRenderState state, float partialTick, CallbackInfo ci) {
        if (actor instanceof AbstractClientPlayer player) AiHeroSkins.showLayers(state, AiHeroSkins.body(player));
    }
}
