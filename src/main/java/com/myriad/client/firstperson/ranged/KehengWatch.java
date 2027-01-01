package com.myriad.client.firstperson.ranged;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.registry.ModItems;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Matrix4f;

/** Seven independent item layers sharing the rapier's read-only frame. */
final class KehengWatch {
    private KehengWatch(){}
    static void swing(Matrix4f weapon,LivingEntity actor,KehengRapierPoseTracker.Snapshot snap,int hand,boolean reduced){
        int phase=KehengRapierPoseTracker.phase(actor);
        if(phase==2)return;
        double u=snap.actionProgress();
        float sweep=(float)(Math.sin(Math.PI*u)*Math.cos(Math.PI*u*1.4))*(phase==0?1:-1)*hand;
        float grip=KehengRapierPose.GRIP_Y;
        weapon.translate(0,grip,0).rotateZ((reduced?.37f:.92f)*sweep).rotateY(.52f*sweep).translate(0,-grip,0);
    }
    static void draw(LivingEntity actor,PoseStack stack,SubmitNodeCollector out,int light,
                     KehengRapierPoseTracker.Snapshot snap,boolean local,boolean reduced){
        double now=snap.clockTicks();
        boolean reverse=snap.action()==KehengRapierPoseTracker.Action.RA_DOME;
        boolean stopped=local?ClientDataHolder.buffTicks("g1_keheng_field")>0:
                snap.action()==KehengRapierPoseTracker.Action.RB_LINE;
        boolean echo=local?ClientDataHolder.buffTicks("g1_keheng_echo")>0:snap.followField();
        int charges=local?ClientDataHolder.syncedCounter("g1_keheng_charges"):2;
        float power=local?Math.min(1,ClientDataHolder.syncedCounter("g1_keheng_heal")/750f):0;
        int cd=local?ClientDataHolder.cooldownTicks(3):0;
        double turn=now*Math.PI/600*(reverse?-12:1);
        float factor=reduced?0:1;
        float elapsed=(float)Math.max(0,snap.inspectProgress());
        float open=elapsed==0?.8f:(float)Math.sin(Math.PI*elapsed);
        layer(actor,stack,out,light,ModItems.WATCH_CASE.get(),new Matrix4f());
        layer(actor,stack,out,light,ModItems.WATCH_GEAR.get(),new Matrix4f().rotateZ((float)(-turn*factor*(echo?12:1.8))));
        layer(actor,stack,out,light,ModItems.WATCH_HOUR.get(),new Matrix4f().rotateZ(-.9f-power*3.6f));
        layer(actor,stack,out,light,ModItems.WATCH_MINUTE.get(),new Matrix4f().rotateZ(cd>0?-cd*.005f:1.3f));
        layer(actor,stack,out,stopped?0xf000f0:light,ModItems.WATCH_SECOND.get(),new Matrix4f().rotateZ(stopped?0:(float)-turn));
        for(int i=0;i<charges;i++)layer(actor,stack,out,0xf000f0,ModItems.WATCH_GEM.get(),
                new Matrix4f().translate((i==0?-1:1)*1.66f/16,0,0));
        if(local && charges<2){
            float period=Math.max(1,ClientDataHolder.syncedCounter("g1_keheng_period"));
            float progress=1-Math.clamp(ClientDataHolder.buffTicks("g1_keheng_recharge")/period,0,1);
            if(progress>.03f)layer(actor,stack,out,light,ModItems.WATCH_GEM.get(),new Matrix4f()
                    .translate((charges==0?-1:1)*1.66f/16,0,0).scale(progress));
        }
        // Reuse the emissive watch hand as a narrow line. Keep the effect on the dial
        // and never copy private damage information to another player's model.
        if(local && stopped && ClientDataHolder.get()!=null
                && ClientDataHolder.get().buffs().keySet().stream().anyMatch(k->k.startsWith("g1_keheng_due/"))){
            for(int i=0;i<3;i++){
                float angle=.45f+2.1f*i;
                var crack=new Matrix4f().translate(0,0,.14f).rotateZ(angle);
                line(actor,stack,out,crack,.12f);
                crack.translate(0,.12f,0).rotateZ(i==1?.67f:-.51f);
                line(actor,stack,out,crack,.095f);
                crack.translate(0,.095f,0).rotateZ(i==1?-.9f:.86f);
                line(actor,stack,out,crack,.075f);
            }
        }
        if(local && cd>0){
            int rank=ClientDataHolder.get().skillLevels().getOrDefault("keheng_zhongke",0);
            int duration=rank>0?com.myriad.character.FirstGroupSkills.node("keheng",7).getCooldownTicks(rank):
                    com.myriad.character.FirstGroupSkills.node("keheng",6).getCooldownTicks(
                            Math.max(1,ClientDataHolder.get().skillLevels().getOrDefault("keheng_yimiao",1)));
            float angle=(float)(2*Math.PI*Math.clamp((double)cd/Math.max(1,duration),0,1));
            layer(actor,stack,out,0xf000f0,ModItems.WATCH_GEM.get(),new Matrix4f()
                    .rotateZ(angle).translate(0,.407f,.075f).scale(.65f).translate(0,5.47f/16,-1.45f/16));
        }
        if(local && ClientDataHolder.buffTicks("g1_keheng_foresight_cd")>0)open=0;
        float hinge=6f/16;
        layer(actor,stack,out,light,ModItems.WATCH_LID.get(),new Matrix4f()
                .translate(0,-hinge,.19f).rotateX(1.8f+open*.65f).translate(0,hinge,-.19f));
    }
    /** Each rigid group retains the original UVs, pivot and rest-space coordinates. */
    static boolean reconstruct(LivingEntity owner,PoseStack pose,SubmitNodeCollector out,int light,
                               double progress,boolean reduced){
        if(progress<=.35||progress>=.775||reduced)return false;
        float spread=(float)(KehengRapierPoseTracker.smooth(Math.clamp((progress-.35)/.15,0,1))
                *KehengRapierPoseTracker.smooth(Math.clamp((.775-progress)/.15,0,1)));
        for(int i=0;i<24;i++){
            double angle=i*2.399963+progress*4;
            var mesh=ModItems.HENGKE.get().getDefaultInstance();
            mesh.set(net.minecraft.core.component.DataComponents.ITEM_MODEL,
                    net.minecraft.resources.Identifier.fromNamespaceAndPath("myriad","keheng_piece_"+i));
            pose.pushPose();
            try{
                float radius=spread*(.102f+.036f*(i%4));
                pose.mulPose(new Matrix4f().translate(radius*(float)Math.cos(angle),
                        spread*(i%5-2)*.042f,radius*(float)Math.sin(angle)).rotateY(spread*(float)angle*.035f));
                ClientItemRenderer.submit(owner,mesh,ItemDisplayContext.NONE,pose,out,light);
            }finally{pose.popPose();}
        }
        return true;
    }

    private static void line(LivingEntity actor,PoseStack stack,SubmitNodeCollector out,Matrix4f pivot,float length){
        layer(actor,stack,out,0xf000f0,ModItems.WATCH_SECOND.get(),new Matrix4f(pivot)
                .scale(.7f,length*16/5.3f,.55f).translate(0,.82f/16,-1.76f/16));
    }

    private static void layer(LivingEntity owner,PoseStack pose,SubmitNodeCollector out,int light,Item part,Matrix4f matrix){
        pose.pushPose();
        try{
            pose.mulPose(matrix);
            ClientItemRenderer.submit(owner,part.getDefaultInstance(),ItemDisplayContext.NONE,pose,out,light);
        }finally{pose.popPose();}
    }
}
