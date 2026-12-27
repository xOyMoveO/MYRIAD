package com.myriad.gametest.mixin;

import com.myriad.client.MapMotionCapture;
import com.myriad.client.render.MinimapOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinimapOverlay.class)
abstract class MapCostMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private static void myriadTest$begin(CallbackInfo ci) {
        if (MapMotionCapture.ENABLED) MapMotionCapture.begin();
    }

    @Inject(method = "render", at = @At("RETURN"))
    private static void myriadTest$end(CallbackInfo ci) {
        if (MapMotionCapture.ENABLED) MapMotionCapture.end();
    }
}
