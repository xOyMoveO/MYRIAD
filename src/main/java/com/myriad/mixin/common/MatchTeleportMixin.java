package com.myriad.mixin.common;

import com.myriad.game.GameManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
abstract class MatchTeleportMixin {
    @Inject(method = "teleport(Lnet/minecraft/world/level/portal/TeleportTransition;)Lnet/minecraft/server/level/ServerPlayer;",
            at = @At("HEAD"), cancellable = true)
    private void myriad$guardTransfer(TeleportTransition transition, CallbackInfoReturnable<ServerPlayer> cir) {
        var player = (ServerPlayer) (Object) this;
        if (!GameManager.restrictsCombat(player)) return;
        var target = PositionMoveRotation.calculateAbsolute(PositionMoveRotation.of(player),
                PositionMoveRotation.of(transition), transition.relatives());
        if (GameManager.get().rejectsTeleport(player, transition.newLevel(), target.position())) cir.setReturnValue(null);
    }
}
