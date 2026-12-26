package com.myriad.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.character.skills.huzuo.ActorEntity;
import com.myriad.client.LobbyClient;
import com.myriad.client.state.TwinClient;
import com.myriad.registry.ModItems;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.*;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;

/** Paper actors and the reserve share the same articulated wardrobe as the controlled body. */
public final class OperaRenderer extends EntityRenderer<ActorEntity,OperaRenderer.State> {
    private final ItemModelResolver resolver;
    public OperaRenderer(EntityRendererProvider.Context context) {
        super(context);
        resolver=context.getItemModelResolver();
    }
    public static final class State extends EntityRenderState {
        final ItemStackRenderState[] pieces=new ItemStackRenderState[8];
        float yaw,step,flutter,strike;
        boolean visible,wei,friendly;
        State() { java.util.Arrays.setAll(pieces,i->new ItemStackRenderState()); }
    }
    @Override public State createRenderState() { return new State(); }
    @Override public void extractRenderState(ActorEntity entity,State s,float partial) {
        super.extractRenderState(entity,s,partial);
        var costume=TwinClient.pose(entity.getId());
        s.visible=costume!=null && !s.isInvisible;
        var mc=net.minecraft.client.Minecraft.getInstance();
        if (mc.player!=null && entity.ownerId()==mc.player.getId() && mc.options.getCameraType().isFirstPerson()
                && mc.getCameraEntity()==mc.player && entity.distanceToSqr(mc.player)<1.44) s.visible=false;
        if (!s.visible) return;
        s.wei=costume.wei();
        s.friendly=costume.friendlyPaper();
        s.yaw=entity.getYRot(partial);
        float age=entity.tickCount+partial;
        s.step=(entity.look()&8)==0?0:(float)Math.sin(age*.57)*.58f;
        s.flutter=LobbyClient.reducedMotion()?0:(float)Math.sin(age*.15)*.13f;
        s.strike=(entity.look()&16)==0?0:1.4f;
        String root=s.wei?"opera_wei_":"opera_zuo_";
        String[] parts={"hair","mask","coat","arm","leg","ribbon",s.wei?"opera_long":"red_thread","opera_short"};
        for (int i=0;i<parts.length;i++) {
            var item=ModItems.RED_THREAD.get().getDefaultInstance();
            item.set(DataComponents.ITEM_MODEL,Identifier.parse("myriad:"+(i<6?root:"")+parts[i]));
            resolver.updateForLiving(s.pieces[i],item,ItemDisplayContext.NONE,entity);
        }
    }
    private static void draw(State s,PoseStack pose,SubmitNodeCollector out,int index,float x,float y,float z,float pitch,float roll) {
        pose.pushPose();
        pose.translate(x/16,y/16,z/16);
        pose.rotate(Axis.XP,pitch);
        pose.rotate(Axis.ZP,roll);
        s.pieces[index].submit(pose,out,s.lightCoords,OverlayTexture.NO_OVERLAY,s.outlineColor);
        pose.popPose();
    }
    @Override public void submit(State s,PoseStack pose,SubmitNodeCollector out,CameraRenderState camera) {
        if (!s.visible) return;
        pose.pushPose();
        pose.rotate(Axis.YP,(float)Math.toRadians(-s.yaw));
        draw(s,pose,out,2,0,18,0,0,0);
        draw(s,pose,out,0,0,28,0,.06f,0);
        draw(s,pose,out,1,0,27.4f,4.85f,.16f,s.wei?0:.13f);
        if (s.friendly) {
            pose.pushPose();
            pose.translate(0,2.36,0);
            pose.scale(.42f,.42f,.42f);
            draw(s,pose,out,1,0,0,0,0,.36f);
            pose.popPose();
        }
        for (int sign:new int[]{-1,1}) {
            draw(s,pose,out,5,sign*5.2f,23,-3.8f,.3f+s.flutter,sign*(.93f+s.flutter));
            pose.pushPose();
            pose.translate(sign*.131, .75,0);
            pose.rotate(Axis.XP,sign*s.step);
            draw(s,pose,out,4,0,-6,0,0,0);
            pose.popPose();
            pose.pushPose();
            pose.translate(sign*.393,1.38,0);
            pose.rotate(Axis.XP,-sign*s.step-.19f-s.strike);
            draw(s,pose,out,3,0,-4,0,0,0);
            if (sign<0 || s.wei) draw(s,pose,out,sign<0?6:7,0,-9,2.4f,s.wei?-.59f:.33f,-sign*(s.wei?2.02f:.84f));
            pose.popPose();
        }
        pose.popPose();
    }
}
