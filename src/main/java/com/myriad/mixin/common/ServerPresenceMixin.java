package com.myriad.mixin.common;

import com.myriad.network.ServerPresence;
import net.minecraft.network.protocol.status.ServerStatus;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MinecraftServer.class)
abstract class ServerPresenceMixin {
    @Inject(method = "buildServerStatus", at = @At("RETURN"))
    private void myriad$freezeStatus(CallbackInfoReturnable<ServerStatus> cir) {
        ServerPresence.capture((MinecraftServer)(Object)this, cir.getReturnValue());
    }
}
