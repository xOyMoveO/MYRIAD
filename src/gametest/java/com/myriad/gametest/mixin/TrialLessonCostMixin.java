package com.myriad.gametest.mixin;

import com.myriad.client.TrialMetrics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(com.myriad.game.intro.Trial.class)
abstract class TrialLessonCostMixin {
    @Inject(method="tick",at=@At("HEAD"))
    private static void myriadTest$begin(CallbackInfo ci) {
        if (TrialMetrics.ENABLED) TrialMetrics.LESSON.start();
    }

    @Inject(method="tick",at=@At("RETURN"))
    private static void myriadTest$end(CallbackInfo ci) {
        if (TrialMetrics.ENABLED) TrialMetrics.LESSON.end();
    }
}
