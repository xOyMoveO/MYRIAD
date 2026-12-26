package com.myriad.mixin.common;

import com.myriad.character.skills.jie.JieState;
import com.myriad.character.skills.jie.JieWallPhase;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class JieServerMoveMixin implements com.myriad.character.skills.jie.JieWallPhase.TeleportSequence {
    @org.spongepowered.asm.mixin.Shadow private int awaitingTeleport;
    @Override public int myriad$teleportSequence() { return awaitingTeleport; }

    @Inject(method = "isEntityCollidingWithAnythingNew", at = @At("HEAD"), cancellable = true)
    private void myriad$allowRiftWallMovement(LevelReader level, Entity entity, AABB oldBox,
            double x, double y, double z, CallbackInfoReturnable<Boolean> cir) {
        if (entity instanceof ServerPlayer player && JieState.canPhase(player)) {
            AABB target = entity.getBoundingBox().move(x - entity.getX(), y - entity.getY(), z - entity.getZ());
            cir.setReturnValue(JieWallPhase.blockedPath(player, oldBox, target));
        }
    }
}
