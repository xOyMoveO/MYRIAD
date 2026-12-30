package com.myriad.mixin.client;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(ItemInHandLayer.class)
public abstract class ShuoHeldLightMixin {
    @SuppressWarnings({"unchecked","rawtypes"})
    @Inject(method="submitArmWithItem",at=@At("HEAD"),cancellable=true)
    private void myriad$closedLeftHand(ArmedEntityRenderState state,ItemStackRenderState rendered,ItemStack item,HumanoidArm arm,PoseStack stack,SubmitNodeCollector collector,int light,CallbackInfo ci){
        var layer=(ItemInHandLayer<?,?>)(Object)this;
        if (com.myriad.client.gui.lobby.HeroStage.isPreview(state)) {
            if (com.myriad.client.render.HeroStageGarb.submit(layer.getParentModel(),state,arm,stack,collector,light)) ci.cancel();
            else if (!(state instanceof net.minecraft.client.renderer.entity.state.AvatarRenderState avatar)
                    || com.myriad.client.gui.lobby.HeroStage.actor(avatar) == null) return;
        } else if (com.myriad.client.render.HeroGarbRenderer.submit(layer.getParentModel(),state,item,arm,stack,collector,light)) {
            ci.cancel();
            return;
        }
        if (com.myriad.client.firstperson.dagger.OperaHeldView.submit((net.minecraft.client.model.ArmedModel)layer.getParentModel(),state,item,arm,stack,collector,light)) { ci.cancel(); return; }
        if (com.myriad.client.firstperson.hand.FrostStaffHeldView.submit((net.minecraft.client.model.ArmedModel)layer.getParentModel(),state,item,arm,stack,collector,light)) { ci.cancel(); return; }
        if(com.myriad.client.firstperson.heavy.FlameHeldView.submit(layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.dagger.CenduHeldView.submit(layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.hand.SulanHeldView.submit(layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.hand.InkHeldView.submit(layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.heavy.RivetHeldView.held((net.minecraft.client.model.ArmedModel)layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.JieHeldView.submit((net.minecraft.client.model.ArmedModel)layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.QianyaHeldView.submit((net.minecraft.client.model.ArmedModel)layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.ranged.LuoxiaBowView.held((net.minecraft.client.model.ArmedModel)layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.ranged.YikeWeaponView.held((net.minecraft.client.model.ArmedModel)layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.ranged.OrbitHeldView.submit((net.minecraft.client.model.ArmedModel)layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.hand.HerbStaffHeldView.submit((net.minecraft.client.model.ArmedModel)layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.hand.SpiritBellHeldView.submit((net.minecraft.client.model.ArmedModel)layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.blade.JadeSwordHeldView.submit((net.minecraft.client.model.ArmedModel)layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.dagger.ShadowDaggerHeldView.submit((net.minecraft.client.model.ArmedModel)layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.blade.ThunderBladeHeldView.submit((net.minecraft.client.model.ArmedModel)layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.blade.WarBladeHeldView.submit((net.minecraft.client.model.ArmedModel)layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.ranged.KehengHeldView.submit(layer.getParentModel(),state,item,arm,stack,collector,light)){ci.cancel();return;}
        if(com.myriad.client.firstperson.blade.ShuoHeldView.submit((net.minecraft.client.model.ArmedModel)layer.getParentModel(),state,item,arm,stack,collector,light))ci.cancel();
    }
    @Inject(method="submitArmWithItem",at=@At(value="INVOKE",target="Lnet/minecraft/client/renderer/item/ItemStackRenderState;submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;III)V"))
    private void myriad$bladeLight(ArmedEntityRenderState state,ItemStackRenderState rendered,ItemStack item,HumanoidArm arm,PoseStack stack,SubmitNodeCollector collector,int light,CallbackInfo ci){
        com.myriad.client.firstperson.hand.WarBladeHeldView.submit(state,item,arm,stack,collector);
        com.myriad.client.firstperson.blade.ShuoHeldLight.submit(state,item,arm,stack,collector);
    }
}
