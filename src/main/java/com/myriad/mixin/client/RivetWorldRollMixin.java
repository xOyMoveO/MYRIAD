package com.myriad.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.firstperson.heavy.RivetImpactCamera;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(GameRenderer.class)
public abstract class RivetWorldRollMixin {
    // renderLevel builds its own identity pose here, before vanilla hurt and walking bob.
    // renderItemInHand calls bobHurt with a different stack.
    @ModifyArg(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;bobHurt(Lnet/minecraft/client/renderer/state/level/CameraRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;)V"),
            index = 1)
    private PoseStack myriad$rollWorldForRivetSmash(PoseStack stack) {
        RivetImpactCamera.applyToWorld(stack);
        com.myriad.client.firstperson.blade.ShuoView.applyImpact(stack);
        com.myriad.client.firstperson.JieView.applyImpact(stack);
        com.myriad.client.firstperson.QianyaView.applyImpact(stack);
        com.myriad.client.firstperson.dagger.OperaView.applyImpact(stack);
        com.myriad.client.firstperson.hand.HerbStaffView.applyImpact(stack);
        com.myriad.client.firstperson.hand.FrostStaffView.applyImpact(stack);
        com.myriad.client.firstperson.hand.SpiritBellView.applyImpact(stack);
        com.myriad.client.firstperson.blade.JadeSwordView.applyImpact(stack);
        com.myriad.client.firstperson.dagger.ShadowDaggerView.applyImpact(stack);
        com.myriad.client.firstperson.blade.ThunderBladeView.applyImpact(stack);
        com.myriad.client.firstperson.ranged.LuoxiaBowView.applyImpact(stack);
        com.myriad.client.firstperson.ranged.YikeWeaponView.applyImpact(stack);
        com.myriad.client.firstperson.blade.WarBladeView.applyImpact(stack);
        com.myriad.client.firstperson.heavy.FlameDaoView.applyImpact(stack);
        com.myriad.client.firstperson.hand.InkFlagView.applyImpact(stack);
        com.myriad.client.firstperson.ranged.KehengView.applyImpact(stack);
        com.myriad.client.firstperson.dagger.CenduSpearView.applyImpact(stack);
        return stack;
    }
}
