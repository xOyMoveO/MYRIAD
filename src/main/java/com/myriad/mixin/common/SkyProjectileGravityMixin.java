package com.myriad.mixin.common;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.myriad.combat.effect.VanillaArrowTime;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Preserve the vanilla and action-time integrators, including a zero-gravity projectile. */
@Mixin(Entity.class)
abstract class SkyProjectileGravityMixin {
    @ModifyReturnValue(method="getGravity",at=@At("RETURN"))
    private double myriad$skyBallistics(double base) {
        return base!=0 && (Object)this instanceof Projectile shot
                ? base*VanillaArrowTime.gravity(shot) : base;
    }
}
