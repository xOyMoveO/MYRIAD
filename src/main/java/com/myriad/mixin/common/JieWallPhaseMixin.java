package com.myriad.mixin.common;

import com.myriad.character.skills.jie.JieWallPhase;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
abstract class JieWallPhaseMixin {
    @Inject(method = "isInWall", at = @At("HEAD"), cancellable = true)
    private void myriad$noSuffocationInRift(CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof Player player && JieWallPhase.active(player)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "collide", at = @At("RETURN"), cancellable = true)
    private void myriad$smoothWallPhase(Vec3 movement, CallbackInfoReturnable<Vec3> cir) {
        if ((Object) this instanceof Player player) {
            Vec3 phased = JieWallPhase.collide(player, movement, cir.getReturnValue());
            if (phased != null) cir.setReturnValue(phased);
        }
    }
}
