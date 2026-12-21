package com.myriad.character.skills.lingyuan;

import com.myriad.character.ability.*;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.*;
import java.util.*;
import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;

/** Giant sword silhouette, stable overhead pivot, layered painted energy and a full-length impact. */
public final class HeavenSwordVfx {
    private static final int CYAN=0x39E8ED,GOLD=0xFFD45C,WHITE=0xF5FCFF;
    private HeavenSwordVfx(){}
    public static boolean owns(AbilityVfxPayload p){
        if(p.theme()!=5||p.variant()!=7)return false;
        return p.kind()==CHARGE||p.kind()==ARC||p.kind()==BEAM
                ||(p.kind()==TRAIL&&p.angle()==SwordVisuals.RETURNING)
                ||(p.kind()==FLIGHT&&p.angle()==SwordVisuals.RETURNING)
                ||(p.kind()==BURST&&p.anchor()>=0&&p.angle()==HeavenSwordSkill.STUN_TICKS);
    }
    public static AABB bounds(AbilityVfxPayload p){return new AABB(p.from(),p.to()).inflate(11,19,11);}
    public static List<Quad> build(AbilityVfxPayload p,float age,boolean low){
        var b=new AbilityMeshBuilder(p,age,low,256);var out=new ArrayList<Quad>();
        var px=new SwordPixelLayers(out,b.fade,low,p.started(),age);
        Vec3 raw=direction(p.from(),p.to()),f=raw.multiply(1,0,1).normalize();
        if(f.lengthSqr()<1E-8)f=Z;
        Vec3 right=side(f),at=p.from(),end=at.add(f.scale(HeavenSwordSkill.REACH));
        double phase=SwordFlipbook.phase(p.started(),age);
        double halfWidth=p.radius()>0?p.radius():HeavenSwordSkill.WIDTH/2;
        if(p.kind()==TRAIL){
            // Eligible-sword gather preview: light ascending guide only (no flying sword model).
            int dots=low?3:5;
            for(int i=0;i<dots;i++){
                double t0=(i+.15)/dots,t1=(i+.65)/dots;
                b.line(p.from().lerp(p.to(),t0),p.from().lerp(p.to(),t1),side(raw),.055,CYAN,.75);
            }
            px.chip(p.from().add(0,.1,0),.14,CYAN,.75);
        }else if(p.kind()==FLIGHT){
            // Actual absorption: ground swords fly upward into the overhead giant-sword pivot.
            double travel=Math.clamp(b.progress*1.15,0,1);
            Vec3 tip=p.from().lerp(p.to(),travel);
            double length=Math.min(1.55,p.from().distanceTo(p.to()));
            if(travel<1)SwordModelAsset.append(out,"body_lod",SwordModelAsset.centerAtTip(tip,raw,length),raw,length,0,b.fade);
            Vec3 tail=p.from().distanceToSqr(tip)>6?tip.subtract(raw.scale(2.4)):p.from();
            px.clippedWake(tail,tip,.18,phase);
            JadeInlay.stroke(b,tail,tip,side(raw),.16,.95);
            px.chip(tip,.16,WHITE,.95);
        }else if(p.kind()==BURST){
            // Enhanced hit stun cue only (distinct from W/R-A ground triangle lock).
            Vec3 head=at.add(0,2.1,0);
            double r=.55+.35*b.progress;
            b.ring(head,r,.075,GOLD,.98);
            if(!low){
                b.ring(head.add(0,.14,0),r*.62,.045,WHITE,.92);
                for(int i=0;i<4;i++){
                    double a=phase*.6+i*Math.PI/2;
                    Vec3 pt=circle(head,r,a,0);
                    b.line(pt,pt.add(0,.28,0),side(pt.subtract(head)),.05,WHITE,.95);
                }
            }
            px.chip(head,.18,GOLD,.95);
        }else if(p.kind()==CHARGE){
            double progress=Math.clamp(p.angle()/360.0+age/HeavenSwordSkill.CHARGE_TICKS,0,1);
            double length=12+5*progress;
            Vec3 blade=bladeDirection(f,Math.toRadians(-18));
            Vec3 pivot=at.subtract(f.scale(.6)).add(0,1.2,0);
            append(out,low,pivot,blade,right,length,(float)(b.fade*(.45+.5*progress)));
            Vec3 middle=pivot.add(blade.scale(length*.42));
            // A collar transverse to the rising blade reads from both flanks.
            JadeInlay.gate(b,middle,blade,1.8+progress*1.13,phase);
            if(!low){
                for(int sign=-1;sign<=1;sign+=2){
                    Vec3 edge=cuttingEdge(blade,f).scale(sign*.93);
                    Vec3 base=pivot.add(edge).add(blade.scale(2));
                    Vec3 crest=base.add(blade.scale((length-4)*(.3+.7*progress)));
                    JadeInlay.stroke(b,base,crest,f,.24,.91);
                    JadeInlay.gem(b,crest,blade,f,.39,.98);
                }
            }
            px.halo(middle,raw,1.0+progress*.45,phase*.2);
            JadeInlay.stroke(b,pivot.add(blade.scale(1.6)),pivot.add(blade.scale(length-1.7)),
                    right,.34,.88);
            px.ring(pivot.add(0,-1.1,0),.52+progress*.22,phase*.2,GOLD);
            if(!low)px.chip(middle,.16,WHITE,.55);
            px.crown(middle,raw,.65+progress*.25,-phase);
            px.wake(pivot.add(blade),pivot.add(blade.scale(length-2)),.3+progress*.08,phase);
            footprint(b,at,end,right,halfWidth,progress,true);
        }else if(p.kind()==ARC){
            double progress=Math.clamp(age/HeavenSwordSkill.CHOP_TICKS,0,1);
            // Acceleration into the ground, followed by a brief held silhouette, not a flying sword.
            double eased=progress*progress;
            double angle=Math.toRadians(-18+112*eased);
            Vec3 pivot=at.subtract(f.scale(.6)).add(0,1.2,0),blade=bladeDirection(f,angle);
            append(out,low,pivot,blade,right,17,b.fade*.96f);
            if(!low&&progress>0&&progress<1){
                Vec3 previous=bladeDirection(f,angle-Math.toRadians(16));
                SwordModelAsset.appendOriented(out,"body_lod",pivot.add(previous.scale(17*.5-1.4)),previous,cuttingEdge(previous,f),17,b.fade*.22f);
            }
            SwordSweepLayers.append(out,p,age,low,pivot,f,angle,progress,b.fade);
            px.wake(pivot.add(blade.scale(1.5)),pivot.add(blade.scale(15.6)),.38,phase);
            px.slash(pivot.add(blade.scale(10)),raw,1.35,Math.PI/2);
            footprint(b,at,end,right,halfWidth,1,false);
        }else{
            // Visible fissure occupies the same 15x3 (or 15x4.5 enhanced) footprint as the server hit, not a moving beam.
            footprint(b,at,end,right,halfWidth,1,false);
            px.wake(at.add(0,.18,0),end.add(0,.18,0),.3,phase);
            int count=low?3:5;
            for(int i=0;i<count;i++){
                Vec3 hit=at.lerp(end,(i+.5)/count).add(0,.22,0);
                px.impact(hit,raw,low?.8:1.15,b.progress);
                if(!low)px.chip(hit.add(right.scale((i%2==0?1:-1)*(1+b.progress*.35))).add(0,.3+b.progress,0),.2,GOLD,1-b.progress*.7);
            }
            if(!low){
                for(int sign=-1;sign<=1;sign+=2){
                    Vec3 offset=right.scale(sign*halfWidth*.82).add(0,.13,0);
                    JadeInlay.stroke(b,at.add(offset),end.add(offset),right,.22,.93);
                }
            }
            px.ring(end.add(0,.08,0),1.4*(.65+b.progress*.35),phase*.2,GOLD);
        }
        out.addAll(b.result());
        if(out.size()>4096)throw new IllegalStateException("Giant sword exceeded its complete-mesh budget");
        return List.copyOf(out);
    }
    private static Vec3 bladeDirection(Vec3 f,double angle){return UP.scale(Math.cos(angle)).add(f.scale(Math.sin(angle)));}
    private static void append(List<Quad> out,boolean low,Vec3 pivot,Vec3 blade,Vec3 right,double length,float alpha){
        // The mesh is wide in local X and thin in local Z. Local X must lead the cut,
        // not point sideways (which would hit with the sword's broad flat).
        Vec3 forward=UP.cross(right).normalize();
        SwordModelAsset.appendOriented(out,low?"body_lod":"body",pivot.add(blade.scale(length*.5-1.4)),blade,cuttingEdge(blade,forward),length,alpha);
    }
    /** Local +X is the cutting edge, tangent to the actual overhead swing at every pitch. */
    public static Vec3 cuttingEdge(Vec3 blade,Vec3 forward){
        Vec3 f=forward.multiply(1,0,1).normalize();if(f.lengthSqr()<1E-8)f=Z;
        return blade.normalize().cross(side(f)).normalize();
    }
    private static void footprint(AbilityMeshBuilder b,Vec3 from,Vec3 to,Vec3 right,double halfWidth,double progress,boolean warning){
        Vec3 a=from.add(0,.065,0),z=to.add(0,.065,0),s=right.scale(halfWidth);
        boolean enhanced=halfWidth>HeavenSwordSkill.WIDTH/2+.01;
        int color=enhanced?JadeInlay.ICE:CYAN;
        b.quad(a.subtract(s),z.subtract(s),z.add(s),a.add(s),color,warning?(enhanced?.14:.10):.18,0);
        b.line(a.subtract(s),z.subtract(s),UP,.07,color,.95);
        b.line(a.add(s),z.add(s),UP,.07,color,.95);
        b.line(a.subtract(s),a.add(s),UP,.07,color,.95);
        b.line(z.subtract(s),z.add(s),UP,.07,color,.95);
        b.line(a,a.lerp(z,Math.max(.02,progress)),UP,warning?.10:.20,WHITE,.98);
        // Sparse inward chevrons keep the warning legible without a filled opaque floor.
        for(int i=1;i<=4;i++){
            Vec3 mid=a.lerp(z,i/5.0),back=mid.subtract(to.subtract(from).normalize().scale(.45));
            if(!b.reduced)JadeInlay.gem(b,mid.add(0,.015,0),direction(from,to),right,.27,.88);
            b.line(back.add(s.scale(.6)),mid,UP,.045,color,.8);
            b.line(back.subtract(s.scale(.6)),mid,UP,.045,color,.8);
        }
    }
}
