package com.myriad.mixin.client;

import com.myriad.MyriadClient;
import com.myriad.client.state.RemotePilot;
import com.myriad.client.state.SkillChargeClient;
import com.myriad.client.render.FogOfWarClient;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LocalPlayer.class)
public abstract class MyriadLocalPlayerMixin {
    // Filter only the crosshair. Mutating isPickable() also changes projectile collision tests.
    @ModifyExpressionValue(method="raycastHitResult", at=@At(value="FIELD",
            target="Lnet/minecraft/world/entity/EntitySelector;CAN_BE_PICKED:Ljava/util/function/Predicate;"))
    private Predicate<Entity> myriad$visibleAttackRange(Predicate<Entity> original) {
        return FogOfWarClient.crosshair(original);
    }

    @ModifyExpressionValue(method="pick(Lnet/minecraft/world/entity/Entity;DDF)Lnet/minecraft/world/phys/HitResult;",
            at=@At(value="FIELD",
            target="Lnet/minecraft/world/entity/EntitySelector;CAN_BE_PICKED:Ljava/util/function/Predicate;"))
    private static Predicate<Entity> myriad$visibleCrosshair(Predicate<Entity> original) {
        return FogOfWarClient.crosshair(original);
    }

    @Inject(method="moveTowardsClosestSpace",at=@At("HEAD"),cancellable=true)
    private void myriad$insideRift(double x, double z, CallbackInfo ci) {
        if (com.myriad.client.state.JieHearing.active()) ci.cancel();
    }
    @Inject(method="tick",at=@At("HEAD"))
    private void myriad$beforeMovement(CallbackInfo ci) { MyriadClient.beforePlayerTick((LocalPlayer)(Object)this); }
    @Inject(method="tick",at=@At("TAIL"))
    private void myriad$afterMovement(CallbackInfo ci) { MyriadClient.afterPlayerTick((LocalPlayer)(Object)this); }
    @Inject(method="aiStep",at=@At(value="INVOKE",target="Lnet/minecraft/client/player/ClientInput;tick()V",shift=At.Shift.AFTER))
    private void myriad$chargeMovement(CallbackInfo ci) {
        var player = (LocalPlayer)(Object)this;
        if (RemotePilot.locked()) RemotePilot.freeze(player);
        else SkillChargeClient.input(player.input);
    }

    @Inject(method="move", at=@At("HEAD"), cancellable=true)
    private void myriad$holdOperator(net.minecraft.world.entity.MoverType type, net.minecraft.world.phys.Vec3 delta,
                                     CallbackInfo ci) {
        if (type == net.minecraft.world.entity.MoverType.SELF && RemotePilot.locked()) ci.cancel();
    }
}
