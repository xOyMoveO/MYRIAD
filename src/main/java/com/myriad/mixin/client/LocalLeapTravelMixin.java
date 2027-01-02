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
        var normal=com.myriad.client.render.SkyBattleView.localUp();
        // Keep the native key stream, but don't integrate a second horizontal step on top
        // of the authoritative surface sweep or accelerate along world Y on jump.
        if (ScriptedView.anchored() || com.myriad.client.render.SkyBattleView.onChain() || normal!=null && normal!=net.minecraft.core.Direction.UP) {
            // The opening anchor may be a block above the pad. Gravity would predict a drop
            // every other tick and force a server correction, even with no keys held.
            player.setDeltaMovement(Vec3.ZERO);
            player.resetFallDistance();
            ci.cancel();
        } else if (LeapMotionClient.travel(player)) ci.cancel();
    }

    /** Q70/Q71: Reduced Sky City gravity extends jump/stair airtime; preserve normal ground-equivalent
     * horizontal cruise speed while airborne so low gravity never slows horizontal movement, and
     * apply the Q71 weightless updraft cushion locally without server velocity packets wiping X/Z speed. */
    @Inject(method = "travel", at = @At("TAIL"))
    private void myriad$preserveLowGravityHorizontalSpeed(Vec3 input, CallbackInfo ci) {
        if (!((Object) this instanceof LocalPlayer player)) return;
        if (player.onGround() || player.isInWater() || player.isFallFlying() || player.isPassenger()) return;
        var frame = com.myriad.client.render.SkyBattleView.current();
        if (frame == null) return;
        double grav = player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.GRAVITY);
        if (grav >= 0.079) return;
        Vec3 v = player.getDeltaMovement();
        double vy = v.y;
        if (com.myriad.game.realm.SkyGravity.tide(frame.tick()) == com.myriad.game.realm.SkyGravity.Tide.WEIGHTLESS
                && frame.action() != com.myriad.network.payload.SkyBattlePayload.Action.FOLD) {
            vy = Math.min(0.18, vy + 0.045);
        }
        double vx = v.x, vz = v.z;
        double inLen2 = input.x * input.x + input.z * input.z;
        if (inLen2 >= 1.0E-4) {
            double yawRad = Math.toRadians(player.getYRot());
            double sin = Math.sin(yawRad), cos = Math.cos(yawRad);
            double norm = Math.sqrt(inLen2);
            double ix = input.x / norm, iz = input.z / norm;
            double dirX = ix * cos - iz * sin;
            double dirZ = iz * cos + ix * sin;
            // Match normal ground cruise speed (~2.15 * movementSpeed, capped so low-G never becomes a speed exploit).
            double targetSpeed = player.getSpeed() * 2.15;
            double curHoriz = Math.hypot(vx, vz);
            if (curHoriz < targetSpeed) {
                double blended = Math.min(targetSpeed, curHoriz + (targetSpeed - curHoriz) * 0.35);
                vx = dirX * blended;
                vz = dirZ * blended;
            }
        }
        if (vx != v.x || vy != v.y || vz != v.z) player.setDeltaMovement(vx, vy, vz);
    }
}
