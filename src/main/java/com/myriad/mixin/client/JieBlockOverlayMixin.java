package com.myriad.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.myriad.client.state.JieHearing;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ScreenEffectRenderer.class)
abstract class JieBlockOverlayMixin {
    @ModifyExpressionValue(method = "submit", at = @At(value = "FIELD", ordinal = 0,
            target = "Lnet/minecraft/client/renderer/state/level/PlayerRenderState;blockOverlay:Lnet/minecraft/client/renderer/state/level/PlayerRenderState$BlockOverlay;"))
    private PlayerRenderState.BlockOverlay myriad$noOpaqueWall(PlayerRenderState.BlockOverlay overlay) {
        return JieHearing.active() ? null : overlay;
    }
}
