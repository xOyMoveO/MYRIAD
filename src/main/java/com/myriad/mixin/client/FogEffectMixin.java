package com.myriad.mixin.client;

import com.myriad.client.render.FogOfWarClient;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class FogEffectMixin {
    // In 26.3 this is the final visual emission, after all effect clocks have advanced.
    @Inject(method = "tickEffects", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"),
            cancellable = true)
    private void myriad$hideStatusParticles(CallbackInfo ci) {
        var actor = (Entity) (Object) this;
        if (actor.level().isClientSide() && FogOfWarClient.hiddenActor(actor)) ci.cancel();
    }

    @Inject(method = "spawnItemParticles", at = @At("HEAD"), cancellable = true)
    private void myriad$hideItemParticles(ItemStack item, int count, CallbackInfo ci) {
        var actor = (Entity) (Object) this;
        if (actor.level().isClientSide() && FogOfWarClient.hiddenActor(actor)) ci.cancel();
    }
}
