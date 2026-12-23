package com.myriad.client.firstperson.ranged;

import com.myriad.client.firstperson.ranged.YikeWeaponView;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.client.state.YikeClientState;
import com.myriad.client.firstperson.WeaponBodyPose;
import com.myriad.client.firstperson.WeaponCastLight;
import com.myriad.client.firstperson.WeaponHands;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.client.*;
import com.myriad.character.skills.yike.YikeWeaponAnimation;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.*;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.*;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.*;
import net.minecraft.world.item.*;
import net.minecraft.world.phys.Vec3;
import com.myriad.client.platform.HandRenderContext;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Weapon-local hinges. The hand stays on the exposed grip in both views, never on a barrel. */
public final class YikeWeaponView {
    private YikeWeaponView(){}
    public static boolean render(HandRenderContext e){
        var mc=Minecraft.getInstance();
        if(mc.player==null||mc.level==null||!ClientDataHolder.modEnabled()||!"yike".equals(ClientDataHolder.characterId())
            ||!mc.player.isAlive()||mc.player.isSpectator()||!mc.player.getMainHandItem().is(ModItems.HONG_LIE.get())
            ||!mc.options.getCameraType().isFirstPerson()||mc.getCameraEntity()!=mc.player||mc.gui.screen()!=null
            ||RespawnSpectatorView.isActive()||e.isCanceled())return false;
        if(e.getHand()==InteractionHand.OFF_HAND){if(mc.player.getOffhandItem().isEmpty()){e.setCanceled(true);return true;}return false;}
        if (!e.getItemStack().is(ModItems.HONG_LIE.get())) return false;
        var state=YikeClientState.get(mc.player.getId());var pose=YikeClientState.weaponPose(mc.player.getId(),e.getPartialTick());
        boolean left=mc.player.getMainArm()==HumanoidArm.LEFT;float mirror=left?-1:1;
        double basicAge=WeaponBodyPose.cannonBasicAge(mc.player,e.getPartialTick());
        var basic=YikeWeaponAnimation.basicMotion(basicAge);
        var layout=YikeWeaponAnimation.firstPersonLayout(state==null?0:state.mode(),pose.aimBlend(),left,basicAge);
        Vector3f palm=new Vector3f((float)layout.palmX(),(float)layout.palmY(),(float)layout.palmZ());
        Vector3f axis=new Vector3f(-.16f*mirror,.26f,-.95f).normalize();
        var aim=state==null?mc.player.getLookAngle():YikeClientState.weaponAim(mc.player.getId(),e.getPartialTick());
        Vec3 camera=mc.player.getLookAngle();var rightParts=YikeWeaponAnimation.screenRight(camera.x,camera.z,mc.player.getYRot());
        Vec3 right=new Vec3(rightParts[0],rightParts[1],rightParts[2]),up=right.cross(camera).normalize();
        var targetAxis=new Vector3f((float)aim.dot(right),(float)aim.dot(up),(float)-aim.dot(camera)).normalize();
        // Rotate the weapon and hand together; the camera remains fully responsive.
        var turn=new Quaternionf().rotationTo(axis,targetAxis);
        float tracking=tracking(mc.player,state,pose,e.getPartialTick());
        new Quaternionf().slerp(turn,tracking).transform(axis);
        if(basic.recoil()>0){
            axis.y+=(float)(.045*basic.recoil());
            axis.normalize();
        }
        var body=WeaponBodyPose.firstPersonCannon(mc.player,e.getPartialTick());
        var local=body.wrist(left);
        local.transformDirection(axis).normalize();
        local.transformPosition(palm);
        double shotAge = WeaponBodyPose.cannonShotAge(mc.player,e.getPartialTick());
        double beamAge = YikeClientState.beamAge(mc.player.getId(),e.getPartialTick());
        double beamPush = beamAge < 0 || beamAge >= 3 ? 0 : .034 * Math.sin(Math.PI * beamAge / 3);
        double kick = WeaponBodyPose.cannonKick(mc.player,shotAge);
        boolean active = state!=null && (state.mode()>0 || state.windup()>=0) || kick>0 || Double.isFinite(basicAge);
        double swayWeight = state!=null && state.mode()==1 ? .18 : state!=null && state.mode()==2 ? .32 : .42;
        WeaponMicroMotion.apply(e,swayWeight,active);
        if (active) e.holdEquipped();
        palm.y -= .44f * e.getEquipProgress();
        double extraRecoil = Double.isFinite(basicAge) ? 0 : kick;
        Matrix4f base=basis(palm,axis).translate(0,(float)(beamPush-extraRecoil),0);
        WeaponHands.draw(e,left,base.transformPosition(new Vector3f()));
        WeaponHands.support(e,left,base.transformPosition(new Vector3f(-mirror*.08f,.42f,.02f)),body.support());
        var stack=e.getPoseStack();
        stack.pushPose();try{stack.mulPose(base);parts(mc.player,stack,e.getSubmitNodeCollector(),e.getPackedLight(),pose,mc.level.getGameTime()+e.getPartialTick());}finally{stack.popPose();}
        double lightAge=Double.isFinite(basicAge)?basicAge:Math.min(shotAge,beamAge);
        WeaponCastLight.submit(e,base,new Vector3f(0,(14.68f+(float)pose.ringSlide())/16,0),new Vector3f(0,1,0),
                lightAge,Double.isFinite(basicAge)?1.4:2.8,Double.isFinite(basicAge)?.12:.18,.055,0xFFD0A7);
        e.setCanceled(true);return true;
    }
    private static float tracking(LivingEntity actor,com.myriad.network.payload.YikeStatePayload state,YikeWeaponAnimation.Pose pose,float partial) {
        float basicBlend=actor==null?0:WeaponBodyPose.cannonBasicAimBlend(actor,partial);
        float stanceOrWindup=Math.max((float)pose.aimBlend(), state!=null && (state.windup()==2 || state.windup()==6)?state.progress():0);
        return Math.max(stanceOrWindup,basicBlend);
    }
    /** Applied before the avatar is submitted; arm and item share the same server-approved sight. */
    public static void pose(HumanoidModel<?> model,HumanoidRenderState state){
        if(!(state instanceof AvatarRenderState avatar)||!state.getMainHandItemStack().is(ModItems.HONG_LIE.get())||!ClientDataHolder.modEnabled())return;
        var mc=Minecraft.getInstance();
        LivingEntity actor=mc.level!=null&&mc.level.getEntity(avatar.id) instanceof LivingEntity l?l:null;
        float partial=partial(state.ageInTicks);var pose=YikeClientState.weaponPose(avatar.id,partial);
        var yikeState=YikeClientState.get(avatar.id);
        float blend=tracking(actor,yikeState,pose,partial);if(blend<=0)return;
        Vec3 aim=yikeState!=null&&(yikeState.mode()>0||yikeState.windup()==2||yikeState.windup()==6)
                ?YikeClientState.weaponAim(avatar.id,partial)
                :(actor!=null?actor.getLookAngle():YikeClientState.weaponAim(avatar.id,partial));
        if(aim.lengthSqr()<1E-8)return;
        float yaw=(float)Math.toDegrees(Math.atan2(-aim.x,aim.z)),pitch=(float)Math.toDegrees(-Math.asin(Math.clamp(aim.y,-1,1)));
        var arm=state.mainArm==HumanoidArm.RIGHT?model.rightArm:model.leftArm;
        arm.xRot+=((float)Math.toRadians(-90+pitch)-arm.xRot)*blend;
        arm.yRot+=(float)Math.toRadians(net.minecraft.util.Mth.wrapDegrees(yaw-state.bodyRot))*blend-arm.yRot*blend;arm.zRot*=1-blend;
    }
    public static boolean held(ArmedModel<ArmedEntityRenderState> model,ArmedEntityRenderState state,ItemStack item,HumanoidArm arm,PoseStack stack,SubmitNodeCollector collector,int light){
        var mc=Minecraft.getInstance();
        if(mc.level==null||!ClientDataHolder.modEnabled()||!(state instanceof AvatarRenderState avatar)||state.isInvisible||avatar.isSpectator
                ||arm!=state.mainArm||!item.is(ModItems.HONG_LIE.get()))return false;
        if(!(mc.level.getEntity(avatar.id) instanceof LivingEntity entity))return false;
        if(mc.player!=entity&&!FogOfWarClient.shouldRenderPlayer(avatar.id))return true;
        float partial=partial(state.ageInTicks);var pose=YikeClientState.weaponPose(avatar.id,partial);
        float track=tracking(entity,YikeClientState.get(avatar.id),pose,partial);
        double basicAge=WeaponBodyPose.cannonBasicAge(entity,partial);
        double basicRecoil=YikeWeaponAnimation.basicMotion(basicAge).recoil();
        stack.pushPose();try{
            model.translateToHand(state,arm,stack);
            // Model origin is the palm at y=10/16 along the actual arm; mesh grip is (8,8,8).
            stack.translate(arm==HumanoidArm.RIGHT?-1f/16:1f/16,10f/16,0);
            stack.rotate(Axis.XP.rotationDegrees((float)(180*(1-track))));
            stack.translate(0,(pose.recoil()-.30*basicRecoil)/16,0);
            parts(entity,stack,collector,light,pose,mc.level.getGameTime()+partial);
        }finally{stack.popPose();}
        return true;
    }
    private static Matrix4f basis(Vector3f origin,Vector3f axis){
        var y=new Vector3f(axis).normalize();var right=YikeWeaponAnimation.gripRight(y.x,y.y,y.z);
        var x=new Vector3f((float)right[0],(float)right[1],(float)right[2]);var z=new Vector3f(x).cross(y).normalize();
        return new Matrix4f().setColumn(0,new Vector4f(x,0)).setColumn(1,new Vector4f(y,0)).setColumn(2,new Vector4f(z,0)).setColumn(3,new Vector4f(origin,1));
    }
    private static void item(LivingEntity owner,PoseStack stack,SubmitNodeCollector collector,int light,Item item){com.myriad.client.platform.ClientItemRenderer.submit(owner,item.getDefaultInstance(),ItemDisplayContext.NONE,stack,collector,light);}
    private static float partial(float age){return age-(float)Math.floor(age);}
    private static void parts(LivingEntity owner,PoseStack stack,SubmitNodeCollector collector,int light,YikeWeaponAnimation.Pose pose,double time){
        stack.pushPose();try{
        item(owner,stack,collector,light,ModItems.HONG_LIE_FRAME.get());
        for(int i=0;i<3;i++){
            stack.pushPose();try{
                stack.translate(0,5.5f/16,0);stack.rotate(Axis.YP.rotationDegrees(i*120));
                stack.rotate(Axis.XP.rotationDegrees((float)pose.petal(i)));
                stack.translate(0,pose.petalSway(i,time)/16,pose.latch()/16);
                item(owner,stack,collector,light,ModItems.HONG_LIE_PETAL.get());
            }finally{stack.popPose();}
        }
        stack.pushPose();try{stack.translate(0,(13.2+pose.ringSlide())/16,0);stack.rotate(Axis.YP.rotationDegrees((float)pose.ringTwist()));
            item(owner,stack,collector,light,ModItems.HONG_LIE_RING.get());}finally{stack.popPose();}
        }finally{stack.popPose();}
    }
}
