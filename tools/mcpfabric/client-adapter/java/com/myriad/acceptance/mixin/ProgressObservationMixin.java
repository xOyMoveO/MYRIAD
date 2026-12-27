package com.myriad.acceptance.mixin;

import com.myriad.acceptance.MatchObservation;
import com.myriad.client.gui.choice.FirstGroupScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = FirstGroupScreen.class, remap = false)
abstract class ProgressObservationMixin {
    @Inject(method = "onReceipt", at = @At("HEAD"))
    private static void myriad$ack(boolean applied, CallbackInfo ci) {
        MatchObservation.receipt(applied);
    }
}
