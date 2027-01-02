package com.myriad.acceptance.mixin;

import com.myriad.acceptance.BeastSamples;
import com.myriad.client.render.WorldbearerRender;
import com.myriad.game.realm.Worldbearer.Pose;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=WorldbearerRender.class,remap=false)
abstract class BeastSampleMixin {
    @Inject(method="observed",at=@At("RETURN"))
    private static void myriad$observe(Pose pose,int available,int visible,long loadNanos,CallbackInfo ci) {
        BeastSamples.frame(pose,available,visible,loadNanos);
    }
}
