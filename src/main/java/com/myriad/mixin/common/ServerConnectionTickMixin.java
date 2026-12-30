package com.myriad.mixin.common;

import com.myriad.character.ability.AbilityRuntime;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Native doTick simulates then restores the last accepted client position. Observe only after that restore. */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerConnectionTickMixin {
    @Shadow public ServerPlayer player;
    @Shadow private boolean clientIsFloating;

    @Inject(method = "handlePlayerPositionChange", at = @At("HEAD"), cancellable = true)
    private void myriad$keepServerPosition(double x, double y, double z, float yaw, float pitch,
                                           boolean onGround, boolean horizontalCollision,
                                           CallbackInfo ci) {
        if (com.myriad.game.duel.DuelCombat.frozen(player)) {
            clientIsFloating = false;
            if (player.position().distanceToSqr(x, y, z) > 1e-6) {
                player.connection.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
            }
            ci.cancel();
            return;
        }
        if (com.myriad.character.skills.qinuo.QinuoState.bodyLocked(player)) {
            clientIsFloating = false;
            ci.cancel();
            return;
        }
        if (AbilityRuntime.ownsLeapPosition(player)) {
            player.absSnapRotationTo(Mth.wrapDegrees(yaw), Mth.wrapDegrees(pitch));
            clientIsFloating = false;
            ci.cancel();
            return;
        }
        // Pure turns and falls still go through vanilla. Correct only a stray step or jump,
        // keeping the new aim on the server and any more recent mouse movement on the client.
        if ((x != player.getX() || z != player.getZ() || y > player.getY())
                && AbilityRuntime.locksWindupMovement(player)) {
            player.absSnapRotationTo(Mth.wrapDegrees(yaw), Mth.wrapDegrees(pitch));
            Vec3 falling = new Vec3(0, Math.min(0, player.getDeltaMovement().y), 0);
            player.connection.teleport(new PositionMoveRotation(player.position(), falling, 0, 0), Relative.ROTATION);
            clientIsFloating = false;
            ci.cancel();
        }
    }
    @Inject(method="tickPlayer",at=@At(value="INVOKE",target="Lnet/minecraft/server/level/ServerPlayer;absSnapTo(DDDFF)V",shift=At.Shift.AFTER))
    private void myriad$acceptedPlayerTick(CallbackInfoReturnable<Boolean> cir) {
        if (com.myriad.game.duel.Duels.frozen(player.getUUID())) {
            clientIsFloating = false;
            return;
        }
        com.myriad.player.PlayerTickSystem.tick(player);
        com.myriad.combat.VanillaMeleeAttack.tickBuffered(player);
    }
}
