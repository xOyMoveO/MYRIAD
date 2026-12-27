package com.myriad.acceptance.mixin;

import com.myriad.acceptance.MatchObservation;
import com.myriad.client.state.MatchScene;
import com.myriad.network.payload.MatchScenePayload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MatchScene.class, remap = false)
abstract class SceneObservationMixin {
    @Inject(method = "receive", at = @At("HEAD"))
    private static void myriad$sample(MatchScenePayload p, CallbackInfo ci) {
        MatchObservation.transition(p);
    }
}
