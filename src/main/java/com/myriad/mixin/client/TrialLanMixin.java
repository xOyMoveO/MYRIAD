package com.myriad.mixin.client;

import com.myriad.game.intro.Trial;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(IntegratedServer.class)
abstract class TrialLanMixin {
    @Inject(method = "publishServer(Lnet/minecraft/server/MinecraftServer$MultiplayerScope;I)Z", at = @At("HEAD"), cancellable = true)
    private void myriad$private(MinecraftServer.MultiplayerScope scope, int port, CallbackInfoReturnable<Boolean> ci) {
        if (Trial.active((IntegratedServer)(Object)this)) ci.setReturnValue(false);
    }
}
