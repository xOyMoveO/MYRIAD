package com.myriad.gametest.mixin;

import com.myriad.client.TrialMetrics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(com.myriad.client.intro.TrialClient.class)
abstract class TrialHudCostMixin {
    @Inject(method="draw",at=@At("HEAD"))
    private static void myriadTest$begin(CallbackInfo ci) {
        if (TrialMetrics.ENABLED) TrialMetrics.HUD.start();
    }

    @Inject(method="draw",at=@At("RETURN"))
    private static void myriadTest$end(CallbackInfo ci) {
        if (TrialMetrics.ENABLED) TrialMetrics.HUD.end();
    }
}
