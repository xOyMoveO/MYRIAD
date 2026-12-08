package com.myriad.mixin.client;

import com.myriad.client.input.LeapMotionClient;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Player.class)
abstract class LocalLeapTravelMixin {
    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void myriad$leapTravel(Vec3 input, CallbackInfo ci) {
        if ((Object) this instanceof LocalPlayer player && LeapMotionClient.travel(player)) ci.cancel();
    }
}
