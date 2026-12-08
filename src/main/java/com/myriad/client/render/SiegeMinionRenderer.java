package com.myriad.client.render;
import com.myriad.game.lane.LaneMinionEntity;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.Identifier;
public final class SiegeMinionRenderer extends MobRenderer<LaneMinionEntity,MinionRenderState,SiegeMinionModel>{
 public SiegeMinionRenderer(EntityRendererProvider.Context context){super(context,new SiegeMinionModel(),.65F);}
 @Override public MinionRenderState createRenderState(){return new MinionRenderState();}
 @Override public Identifier getTextureLocation(MinionRenderState s){return Identifier.parse("myriad:textures/entity/siege_minion_"+(s.style<3?"blue":"red")+".png");}
 @Override public void extractRenderState(LaneMinionEntity e,MinionRenderState s,float partial){super.extractRenderState(e,s,partial);s.style=e.style();s.moving=e.moving();s.attackTicks=Math.max(0,e.attackTicks()-partial);}
 @Override protected void scale(MinionRenderState s,com.mojang.blaze3d.vertex.PoseStack poseStack){poseStack.scale(0.5F,0.5F,0.5F);}
}
