package com.myriad.mixin.client;

import com.myriad.client.gui.astral.WorldCovers;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class AstralWorldCoverMixin {
    // Vanilla's world-thumbnail pass is before the HUD, chat and pause screen are drawn.
    @Inject(method = "tryTakeScreenshotIfNeeded", at = @At("HEAD"))
    private void myriad$cleanFrame(CallbackInfo ci) {
        WorldCovers.onWorldFrame();
    }
}
