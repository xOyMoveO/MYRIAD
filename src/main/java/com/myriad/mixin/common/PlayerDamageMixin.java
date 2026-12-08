package com.myriad.mixin.common;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.myriad.game.training.TrainingGround;
import com.myriad.combat.DamageContext;
import com.myriad.combat.DamageEventSystem;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Player overrides actuallyHurt and does not delegate to LivingEntity. */
@Mixin(Player.class)
public abstract class PlayerDamageMixin {
    @WrapOperation(method = "damageStatsAndHearts", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;sendParticles(Lnet/minecraft/core/particles/ParticleOptions;DDDIDDDD)I"))
    private int myriad$combatDamageParticles(ServerLevel level, ParticleOptions particle,
                                           double x, double y, double z, int count,
                                           double dx, double dy, double dz, double speed, Operation<Integer> original) {
        if (particle == ParticleTypes.DAMAGE_INDICATOR && (Object) this instanceof ServerPlayer player
                && TrainingGround.canFight(player)) return 0;
        return original.call(level, particle, x, y, z, count, dx, dy, dz, speed);
    }

    @WrapMethod(method="actuallyHurt")
    private void myriad$damage(ServerLevel level,DamageSource source,float amount,Operation<Void> original) {
        LivingEntity entity=(LivingEntity)(Object)this;
        var transaction=new DamageContext(entity,source,amount);
        com.myriad.combat.effect.DeathRecaps.incoming(transaction);
        DamageEventSystem.onIncomingDamage(transaction);
        float before=entity.getHealth();
        if(!transaction.isCanceled()&&transaction.getAmount()>0)original.call(level,source,transaction.getAmount());
        float lost = Math.max(0, before - entity.getHealth());
        com.myriad.game.arena.MatchAssists.healthLost(source.getEntity(), entity, lost);
        com.myriad.combat.effect.DeathRecaps.afterHealth(transaction, lost);
        DamageEventSystem.onDamageApplied(transaction,lost);
    }
}
