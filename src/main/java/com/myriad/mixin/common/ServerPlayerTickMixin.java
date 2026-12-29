package com.myriad.mixin.common;

import com.myriad.ServerCallbacks;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(net.minecraft.world.entity.player.Player.class)
public abstract class ServerPlayerTickMixin {
    @Inject(method="tick", at=@At("HEAD"), cancellable=true)
    private void myriad$before(CallbackInfo ci) {
        if ((Object)this instanceof ServerPlayer player) {
            if (com.myriad.game.duel.DuelCombat.frozen(player)) ci.cancel();
            else ServerCallbacks.beforePlayer(player);
        }
    }
}
