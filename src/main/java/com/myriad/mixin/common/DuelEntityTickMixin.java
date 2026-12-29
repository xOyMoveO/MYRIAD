package com.myriad.mixin.common;

import com.myriad.game.duel.DuelCombat;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Suspend only the duel's tracked bodies and projectiles, preserving velocity and tick counters. */
@Mixin(ServerLevel.class)
abstract class DuelEntityTickMixin {
    @Inject(method = "tickNonPassenger", at = @At("HEAD"), cancellable = true)
    private void myriad$pauseDuelObject(Entity entity, CallbackInfo ci) {
        if (DuelCombat.frozen(entity)) ci.cancel();
    }
}
