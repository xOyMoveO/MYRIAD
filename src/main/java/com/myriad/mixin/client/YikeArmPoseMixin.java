package com.myriad.mixin.client;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(HumanoidModel.class)
public abstract class YikeArmPoseMixin {
    @Inject(method="setupAnim(Lnet/minecraft/client/renderer/entity/state/HumanoidRenderState;)V",at=@At("TAIL"))
    private void myriad$yikeGrip(HumanoidRenderState state,CallbackInfo ci){
        var model = (HumanoidModel<?>)(Object)this;
        com.myriad.client.firstperson.ranged.YikeWeaponView.pose(model,state);
        com.myriad.client.firstperson.WeaponBodyPose.pose(model,state);
        com.myriad.client.firstperson.ranged.LuoxiaBowView.pose(model,state);
        com.myriad.client.gui.lobby.HeroStage.perform(model, state);
    }
}
