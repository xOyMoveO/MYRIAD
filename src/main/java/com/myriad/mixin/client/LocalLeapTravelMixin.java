package com.myriad.mixin.client;

import com.myriad.client.input.LeapMotionClient;
import com.myriad.client.input.ScriptedView;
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
        if (!((Object) this instanceof LocalPlayer player)) return;
        if (ScriptedView.anchored()) {
            // The opening anchor may be a block above the pad. Gravity would predict a drop
            // every other tick and force a server correction, even with no keys held.
            player.setDeltaMovement(Vec3.ZERO);
            player.resetFallDistance();
            ci.cancel();
        } else if (LeapMotionClient.travel(player)) ci.cancel();
    }
}
