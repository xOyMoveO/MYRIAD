package com.myriad.mixin.common;

import com.myriad.game.GameManager;
import com.myriad.game.duel.DuelArena;
import com.myriad.game.duel.Duels;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
abstract class MatchTeleportMixin {
    @Inject(method = "setCamera", at = @At("HEAD"), cancellable = true)
    private void myriad$guardDuelCamera(Entity target, CallbackInfo ci) {
        var player = (ServerPlayer) (Object) this;
        if (target != null && target != player && Duels.spectator(player.getUUID())
                && !Duels.mayFollow(player, target)) ci.cancel();
    }

    // Drop an invalid attachment before vanilla copies this tick's hidden position into the viewer.
    @Inject(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;getCamera()Lnet/minecraft/world/entity/Entity;"))
    private void myriad$dropHiddenDuelCamera(CallbackInfo ci) {
        var player = (ServerPlayer) (Object) this;
        if (Duels.spectator(player.getUUID()) && player.getCamera() != player
                && !Duels.mayFollow(player, player.getCamera())) player.setCamera(player);
    }

    @Inject(method = "teleport(Lnet/minecraft/world/level/portal/TeleportTransition;)Lnet/minecraft/server/level/ServerPlayer;",
            at = @At("HEAD"), cancellable = true)
    private void myriad$guardTransfer(TeleportTransition transition, CallbackInfoReturnable<ServerPlayer> cir) {
        var player = (ServerPlayer) (Object) this;
        boolean bound = DuelArena.bound(player);
        boolean restricted = GameManager.restrictsCombat(player);
        if (!bound && !restricted) return;
        var target = PositionMoveRotation.calculateAbsolute(PositionMoveRotation.of(player),
                PositionMoveRotation.of(transition), transition.relatives());
        if (bound && (transition.newLevel() != player.level() || !DuelArena.allowed(target.position()))
                || restricted && GameManager.get().rejectsTeleport(player, transition.newLevel(), target.position()))
            cir.setReturnValue(null);
    }
}
