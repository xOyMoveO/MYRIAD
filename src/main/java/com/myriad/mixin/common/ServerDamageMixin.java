package com.myriad.mixin.common;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.myriad.combat.DamageContext;
import com.myriad.combat.DamageEventSystem;
import com.myriad.combat.DeathEventSystem;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
public abstract class ServerDamageMixin {
    @Inject(method = "onBelowWorld", at = @At("HEAD"), cancellable = true)
    private void myriad$matchVoid(CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayer player
                && DeathEventSystem.onMatchVoid(player)) ci.cancel();
    }

    @Inject(method="playHurtSound", at=@At("HEAD"), cancellable=true)
    private void myriad$fenjueBonusSound(DamageSource source, CallbackInfo ci) {
        if (com.myriad.character.skills.fenjue.FurnaceFeedback.duplicateHurt((LivingEntity)(Object)this, source))
            ci.cancel();
    }

    @WrapMethod(method="actuallyHurt")
    private void myriad$damage(ServerLevel level,DamageSource source,float amount,Operation<Void> original) {
        LivingEntity entity=(LivingEntity)(Object)this;
        var transaction=new DamageContext(entity,source,amount);
        DamageEventSystem.onIncomingDamage(transaction);
        float before=entity.getHealth();
        if(!transaction.isCanceled()&&transaction.getAmount()>0)original.call(level,source,transaction.getAmount());
        DamageEventSystem.onDamageApplied(transaction,Math.max(0,before-entity.getHealth()));
    }
    @Inject(method="knockback(DDDLnet/minecraft/world/damagesource/DamageSource;FZ)V",at=@At("HEAD"),cancellable=true)
    private void myriad$knockback(double strength,double x,double z,DamageSource source,float amount,boolean impulse,CallbackInfo ci) {
        if(DamageEventSystem.blockVanillaKnockback((LivingEntity)(Object)this))ci.cancel();
    }
    @org.spongepowered.asm.mixin.injection.ModifyVariable(method="heal",at=@At("HEAD"),argsOnly=true)
    private float myriad$venomHealing(float amount) {
        return com.myriad.character.skills.yinzhe.GuState.healing((LivingEntity)(Object)this,amount);
    }
    @Inject(method="heal",at=@At("HEAD"))
    private void myriad$heal(float amount,CallbackInfo ci) { com.myriad.combat.CombatHealingEvents.heal((LivingEntity)(Object)this,amount); }
}
