package com.myriad.mixin.client;

import com.myriad.client.render.FogOfWarClient;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
abstract class FogSprintMixin {
    @Inject(method = "spawnSprintParticle", at = @At("HEAD"), cancellable = true)
    private void myriad$hideFootsteps(CallbackInfo ci) {
        var actor = (Entity) (Object) this;
        if (actor.level().isClientSide() && FogOfWarClient.hiddenActor(actor)) ci.cancel();
    }
}
