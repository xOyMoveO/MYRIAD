package com.myriad.acceptance.mixin;

import com.myriad.acceptance.SkySamples;
import com.myriad.client.render.SkyView;
import com.myriad.network.payload.SkyBattlePayload;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=SkyView.class,remap=false)
abstract class SkySampleMixin {
    @Shadow @Final private int quality;
    @Shadow @Final private boolean reduced;

    @Inject(method="skyline",at=@At("RETURN"))
    private void myriad$observe(LevelRenderContext context,Vec3 camera,SkyBattlePayload sky,CallbackInfo ci) {
        SkySamples.frame(sky,quality,reduced);
    }
}
