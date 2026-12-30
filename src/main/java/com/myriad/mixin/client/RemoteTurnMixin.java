package com.myriad.mixin.client;

import com.myriad.client.state.RemotePilot;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
abstract class RemoteTurnMixin {
    @Inject(method = "turn", at = @At("HEAD"), cancellable = true)
    private void myriad$aimRemote(double dx, double dy, CallbackInfo ci) {
        if ((Object) this == Minecraft.getInstance().player && RemotePilot.turn(dx, dy)) ci.cancel();
    }
}
