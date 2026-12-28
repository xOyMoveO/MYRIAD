package com.myriad.mixin.client;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.Opening;
import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelLoadingScreen.class)
abstract class AstralTerrainMixin {
    @Shadow private LevelLoadTracker loadTracker;

    // After Screen extraction and periodic narration, before vanilla draws chunks, text and bar.
    @Inject(method = "extractRenderState", cancellable = true, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/LevelLoadTracker;statusView()Lnet/minecraft/server/level/progress/ChunkLoadStatusView;"))
    private void myriad$terrain(GuiGraphicsExtractor g, int mx, int my, float delta, CallbackInfo ci) {
        if (!Astral.enabled() || !Option.UI_LOADING.on()) return;
        Opening.terrain(g, loadTracker);
        ci.cancel();
    }
}
