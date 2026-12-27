package com.myriad.mixin.client;

import com.myriad.game.intro.Trial;
import net.minecraft.client.Minecraft;
import net.minecraft.client.quickplay.QuickPlayLog;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(QuickPlayLog.class)
abstract class TrialQuickPlayMixin {
    @Inject(method="log",at=@At("HEAD"),cancellable=true)
    private void myriad$skipTrial(Minecraft client, CallbackInfo ci) {
        if (Trial.active(client.getSingleplayerServer())) ci.cancel();
    }
}
