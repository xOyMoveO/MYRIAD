package com.myriad.gametest.mixin;

import com.myriad.client.HudCostCapture;
import com.myriad.client.hud.HudOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HudOverlay.class)
abstract class HudCostMixin {
    @Inject(method="extractRenderState",at=@At("HEAD"))
    private void myriadTest$begin(CallbackInfo ci) {
        if (HudCostCapture.ENABLED) HudCostCapture.begin();
    }

    @Inject(method="extractRenderState",at=@At("RETURN"))
    private void myriadTest$end(CallbackInfo ci) {
        if (HudCostCapture.ENABLED) HudCostCapture.end();
    }
}
