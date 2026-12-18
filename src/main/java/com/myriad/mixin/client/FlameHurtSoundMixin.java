package com.myriad.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.myriad.client.ClientDataHolder;
import com.myriad.registry.ModItems;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** The victim also plays sound from damage events independently of the server sound packet. */
@Mixin(LivingEntity.class)
public abstract class FlameHurtSoundMixin {
    @Unique private int myriad$flameAttacker = -1;
    @Unique private int myriad$flameTick = Integer.MIN_VALUE;

    @ModifyExpressionValue(method = "handleDamageEvent", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;getHurtSound(Lnet/minecraft/world/damagesource/DamageSource;)Lnet/minecraft/sounds/SoundEvent;"))
    private SoundEvent myriad$oneHurtPerCut(SoundEvent original, DamageSource source) {
        if (original == null || !((Object)this instanceof LocalPlayer victim) || !ClientDataHolder.modEnabled()
                || !(source.getEntity() instanceof Player attacker) || attacker == victim
                || !attacker.getMainHandItem().is(ModItems.LIEYANJIAN.get())) return original;
        if (myriad$flameAttacker == attacker.getId() && myriad$flameTick == victim.tickCount) return null;
        myriad$flameAttacker = attacker.getId();
        myriad$flameTick = victim.tickCount;
        return original;
    }
}
