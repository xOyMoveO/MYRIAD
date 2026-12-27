package com.myriad.mixin.client;

import com.myriad.client.hud.MatchSceneOverlay;
import com.myriad.client.state.MatchScene;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Hud.class, priority = 1100)
abstract class MatchViewMixin {
    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void myriad$scene(GuiGraphicsExtractor g, DeltaTracker delta, CallbackInfo ci) {
        if (MatchScene.cinematic()) {
            MatchSceneOverlay.cinematic(g, delta.getGameTimeDeltaPartialTick(false));
            ci.cancel();
        }
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void myriad$openingSignal(GuiGraphicsExtractor g, DeltaTracker delta, CallbackInfo ci) {
        MatchSceneOverlay.signal(g, delta.getGameTimeDeltaPartialTick(false));
    }
}
