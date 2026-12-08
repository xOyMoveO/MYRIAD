package com.myriad.mixin.client;

import com.myriad.client.render.BuildingAnimations;
import com.myriad.game.lane.BuildingVisuals;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Receives vanilla entity events for tower lock-on charge and fire pulses on building ItemDisplays. */
@Mixin(Entity.class)
public abstract class BuildingDisplayEventMixin {
    @Inject(method = "handleEntityEvent(B)V", at = @At("HEAD"), cancellable = true)
    private void myriad$handleBuildingEvent(byte event, CallbackInfo ci) {
        if ((Object) this instanceof Display.ItemDisplay display) {
            if (event == BuildingVisuals.EVENT_TOWER_CHARGE) {
                BuildingAnimations.onCharge(display.getId());
                ci.cancel();
            } else if (event == BuildingVisuals.EVENT_TOWER_FIRE) {
                BuildingAnimations.onFire(display.getId());
                ci.cancel();
            }
        }
    }
}
