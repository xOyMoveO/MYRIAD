package com.myriad.client.firstperson.dagger;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.dagger.CenduMotion.Cue;
import com.myriad.client.firstperson.dagger.CenduMotion.Frame;
import com.myriad.client.platform.ClientItemRenderer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Both views use model-space knots, then solve hanging strands in the view's gravity frame. */
final class CenduDetails {
    static void submit(Player p, ItemStack source, PoseStack stack, SubmitNodeCollector out, int light,
                       Matrix4f item, Frame frame, boolean first, double distance) {
        var copy = source.copy();
        String lod = distance>28 ? "far" : distance>14 ? "mid" : "held";
        copy.set(DataComponents.ITEM_MODEL,Identifier.fromNamespaceAndPath("myriad","liangchao_spear_"+lod));
        stack.pushPose();
        try {
            stack.mulPose(item);
            ClientItemRenderer.submit(p,copy,ItemDisplayContext.NONE,stack,out,light);
        } finally {
            stack.popPose();
        }
        var q = new ArrayList<Quad>();
        var axis = at(item,0,1,0).subtract(at(item,0,0,0)).normalize();
        var down = new Vec3(0,first?-1:1,0);
        double scale = item.getScale(new Vector3f()).x;
        int quality=com.myriad.client.state.ClientPreferences.Option.TIDE_QUALITY.value();
        int count = Math.min(distance>28 ? 1 : distance>14 ? 3 : 7,1+2*quality);
        for (int side : new int[]{-1,1}) {
            var node = at(item,side/16f,8.35f/16,0);
            var outward = node.subtract(at(item,0,8.35f/16,0)).normalize();
            for (int i=1;i<=count;i++) {
                double u = (double)i/count;
                double phase = frame.clock()*.21 - i*.63 + side;
                double curl = frame.full() ? Math.sin(phase+u*5)*.52 : 0;
                double drift = frame.cue()==Cue.BRACE ? .025 : .13+frame.speed()*.36;
                double sweep = switch(frame.cue()) {
                    case SWEEP,TURN -> 2.3*Math.sin(frame.age()*.48-u)*frame.weight();
                    case RECOIL -> Math.sin(phase*9)*.58*frame.weight();
                    case WATCH,KILL,INSPECT -> Math.sin(frame.age()*.29-u)*frame.weight();
                    default -> 0;
                };
                double drag = frame.push()*(frame.age()<5+u ? -2.2 : 1.6);
                if (frame.cue()==Cue.RUSH) drag=-4;
                var dir = down.add(axis.scale(drag-frame.speed()*.8))
                        .add(outward.scale(.32+drift*Math.sin(phase)+curl+sweep*side))
                        .add(axis.cross(outward).scale(frame.full() ? .45*Math.cos(phase+u*5) : .09));
                var end = node.add(dir.normalize().scale(scale*(side<0?.44:.36)/count));
                double width = scale*(.024-.011*u);
                var across = outward.cross(dir).normalize();
                if (Math.abs(across.z)>.8 || across.lengthSqr()<.1) across=dir.cross(new Vec3(0,0,1)).normalize();
                strip(q,node,end,across.scale(width),i==1?0xAD3320:0xE85B32,.99f);
                if (count>=5) {
                    var offset = across.scale(width*1.24);
                    strip(q,node.add(offset),end.add(offset),across.scale(width*.23),0xFFAE60,.94f);
                    strip(q,node.subtract(offset),end.subtract(offset),across.scale(width*.17),0xC3311D,.94f);
                }
                node=end;
            }
        }
        int countCrests=CenduMotion.crests(p);
        if (frame.full() && CenduMotion.surge(p)<1) {
            float y=-1.3f+2.64f*CenduMotion.surge(p);
            strip(q,at(item,0,y,0),at(item,0,y+.16f,0),down.scale(.055*scale),0xFFF8DF,.94f);
        }
        if (distance<28) for (int i=0;i<countCrests;i++) {
            float y=.78f+i*.103f;
            strip(q,at(item,-.068f,y,-.065f),at(item,.068f,y+.03f,-.065f),
                    down.scale(.014*scale),i==2?0xFFB66E:0x81F0E8,
                    p==net.minecraft.client.Minecraft.getInstance().player &&
                    com.myriad.client.ClientDataHolder.buffTicks("g1_cendu_crest_time")<=20 ? .42f:.95f);
        }
        if (distance<14) water(q,item,frame,down,scale);
        AttackTrailRenderer.submit(stack,out,q);
    }

    private static void water(List<Quad> q,Matrix4f m,Frame f,Vec3 down,double scale) {
        boolean watch=f.cue()==Cue.WATCH || f.cue()==Cue.INSPECT;
        if (watch && f.age()>12 && f.age()<46) {
            float y=.72f+(f.age()-12)*.024f;
            strip(q,at(m,-.09f,y,-.06f),at(m,.09f,y,.06f),down.scale(.014*scale),0xCBFFFF,.9f);
        }
        if (f.full() || watch && f.age()>28 || f.cue()==Cue.KILL || f.cue()==Cue.PICK
                || f.cue()==Cue.PLANT || f.cue()==Cue.WIN || f.cue()==Cue.SWEEP) {
            boolean base = !f.full() && (f.cue()==Cue.PLANT || f.cue()==Cue.WIN);
            boolean shed = watch && f.age()>35 || f.cue()==Cue.KILL;
            var center=at(m,0,base?-1.39f:1.04f,0);
            for(int i=0;i<6;i++) {
                double a=f.clock()*.24+i*Math.PI/3;
                double t=(f.age()*.09+i*.17)%1;
                double r=scale*(base?.12+.55*t:.13);
                var bead=center.add(r*Math.cos(a),0,r*Math.sin(a));
                if (!base) bead=bead.add(down.scale(scale*(shed && i%2==0 ? t*t*.64 : f.full()?.12*Math.sin(a):t*t*.56)));
                strip(q,bead,bead.add(down.scale(.035*scale)),new Vec3(.012*scale,0,0),
                        0x89F6EF,(float)(f.full()?.94: (1-t)*f.weight()));
            }
        }
    }
    private static Vec3 at(Matrix4f m,float x,float y,float z) {
        var v=m.transformPosition(new Vector3f(x,y,z));
        return new Vec3(v.x,v.y,v.z);
    }
    private static void strip(List<Quad> q,Vec3 a,Vec3 b,Vec3 v,int color,float alpha) {
        q.add(new Quad(a.subtract(v),b.subtract(v),b.add(v),a.add(v),color,alpha,0,false,.46f,.54f,.46f,.54f));
        q.add(new Quad(a.add(v),b.add(v),b.subtract(v),a.subtract(v),color,alpha,0,true,.46f,.54f,.46f,.54f));
    }
}
