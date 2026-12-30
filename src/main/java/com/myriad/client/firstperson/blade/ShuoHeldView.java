package com.myriad.client.firstperson.blade;

import com.myriad.client.gui.lobby.HeroStage;

import com.myriad.client.firstperson.blade.ShuoHeldView;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.character.skills.shuo.ShuoWeaponState;
import com.myriad.client.*;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.*;
import net.minecraft.client.resources.model.cuboid.*;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.*;
import org.joml.Matrix4f;

/** Paired hip mount follows the avatar, using original sword/sheath meshes and UVs. */
public final class ShuoHeldView {
    private static Object resources;private static ItemTransforms transforms;
    private ShuoHeldView(){}
    public static boolean submit(ArmedModel<ArmedEntityRenderState> model,ArmedEntityRenderState state,ItemStack item,HumanoidArm arm,
            PoseStack stack,SubmitNodeCollector collector,int light){
        var mc=Minecraft.getInstance();
        if(mc.level==null||!ClientDataHolder.modEnabled()||!(state instanceof AvatarRenderState avatar)||state.isInvisible||avatar.isSpectator)return false;
        var main=state.getMainHandItemStack();
        if(!main.is(ModItems.SHUO_SWORD.get()))return false;
        if(!(HeroStage.actor(avatar) instanceof LivingEntity entity))return false;
        if(!HeroStage.isPreview(avatar) && !FogOfWarClient.shouldRenderPlayer(avatar.id)&&(mc.player==null||mc.player.getId()!=avatar.id))return true;
        if(arm!=state.mainArm)return false; // real offhand stays in its original hand
        boolean drawn=ShuoWeaponState.drawn(main);
        float partial=state.ageInTicks-(float)Math.floor(state.ageInTicks);
        float pull=com.myriad.client.firstperson.WeaponBodyPose.unsheathed(entity,partial);
        var hip=mount(arm,state.ageInTicks,entity.isSprinting(),entity.onGround());
        stack.pushPose();
        try {
            stack.mulPose(hip);
            ClientItemRenderer.submit(entity,ModItems.SHUO_SCABBARD.get().getDefaultInstance(),
                    ItemDisplayContext.NONE,stack,collector,light);
        } finally {stack.popPose();}
        if(drawn && pull<0)return false;
        pull=Math.max(0,pull);
        if(transforms==null||resources!=mc.getResourceManager()){
            try(var reader=mc.getResourceManager().getResource(Identifier.fromNamespaceAndPath("myriad","models/item/shuo_sword.json")).orElseThrow().openAsReader()){
                transforms=CuboidModel.fromStream(reader).transforms();resources=mc.getResourceManager();
            }catch(Exception ignored){return false;}
        }
        var blade=grip(model,state,arm,hip,pull,transforms);
        stack.pushPose();
        try {
            stack.mulPose(blade);
            ClientItemRenderer.submit(entity,item,ItemDisplayContext.NONE,stack,collector,light);
        } finally { stack.popPose(); }
        return true;
    }

    public static Matrix4f mount(HumanoidArm arm,float age,boolean sprint,boolean grounded){
        float side=arm==HumanoidArm.RIGHT?1:-1;
        float bounce=(float)Math.sin(age*.42)*(sprint?6:1.4f);
        return new Matrix4f().translation(.315f*side,.74f,-.18f)
                .rotateX((float)Math.toRadians(69+bounce+(grounded?0:7)))
                .rotateZ((float)Math.toRadians(side*9));
    }

    public static Matrix4f grip(ArmedModel<ArmedEntityRenderState> model,ArmedEntityRenderState state,
            HumanoidArm arm,Matrix4f hip,float pull,ItemTransforms transforms){
        float side=arm==HumanoidArm.RIGHT?1:-1;
        var blade=new Matrix4f(hip).translate(0,-ShuoWeaponState.GRIP_TO_MOUTH-Math.min(.96f,pull*1.4f),0);
        if(pull>.68f){
            var hand=new PoseStack();
            model.translateToHand(state,arm,hand);
            hand.rotate(Axis.XP.rotationDegrees(-90));
            hand.rotate(Axis.YP.rotationDegrees(180));
            hand.translate(side/16,2f/16,-10f/16);
            var context=side>0?ItemDisplayContext.THIRD_PERSON_RIGHT_HAND:ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
            transforms.getTransform(context).apply(side<0,hand.last());
            hand.translate(.5,.5,.5);
            var goal=hand.last().pose();
            float blend=ShuoRig.ease((pull-.68f)/.32f);
            var position=blade.getTranslation(new org.joml.Vector3f()).lerp(goal.getTranslation(new org.joml.Vector3f()),blend);
            var rotation=blade.getNormalizedRotation(new org.joml.Quaternionf())
                    .slerp(goal.getUnnormalizedRotation(new org.joml.Quaternionf()),blend);
            blade.translationRotateScale(position,rotation,new org.joml.Vector3f(1).lerp(goal.getScale(new org.joml.Vector3f()),blend));
        }
        return blade;
    }
}
