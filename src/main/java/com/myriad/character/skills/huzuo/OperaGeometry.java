package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
import java.util.*;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

public final class OperaGeometry {
    private OperaGeometry() {}
    private static final RosterProjectileModels MODELS=RosterProjectileModels.load("opera_mesh.json");
    private static final int RED=0xF53525,TEAL=0x26D0C5,GOLD=0xFFCC68;
    public static List<Quad> build(AbilityVfxPayload p,float age,boolean reduced) {
        var g=new AbilityMeshBuilder(p,age,reduced,240);
        var parts=new ArrayList<Quad>();
        Vec3 a=p.from(),b=p.to(),dir=direction(a,b),side=side(dir),up=side.cross(dir).normalize();
        double r=p.radius(),t=g.progress;
        double pulse=reduced?0:Math.sin((p.started()+age)*.19);
        switch (p.kind()) {
            case FLIGHT -> {
                if (age<1) MODELS.append(parts,"red_thread",a.lerp(b,age),dir,.51,OPERA_STEEL,1);
                g.trail(a,b,.105,YIKE_HD_STREAM,RED,.85);
                g.line(a,b,up,.025,GOLD,.86);
                if (!reduced) g.plane(b,side,up,.13,.13,YIKE_HD_SPARK,GOLD,.69);
            }
            case BEAM,TRAIL,CHARGE,WALL -> {
                if (p.personal()) {
                    g.line(a,b,side,r*.42,p.variant()==0?RED:GOLD,.7);
                    if (!reduced) g.plane(a.lerp(b,t),side,UP,.049,.049,YIKE_HD_SPARK,GOLD,.7);
                    break;
                }
                g.line(a,b,UP,Math.max(.024,r*.53),RED,.94);
                g.trail(a,b,Math.max(.055,r),YIKE_HD_STREAM,p.kind()==TRAIL?TEAL:RED,.69);
                if (!reduced) g.plane(a.lerp(b,t),side,up,.13,.13,YIKE_HD_SPARK,GOLD,.93);
            }
            case PILLAR -> {
                var top=b.add(0,.1*pulse,0);
                String key=p.angle()==1?"opera_wei_mask":"opera_zuo_mask";
                MODELS.appendOriented(parts,key,top,UP,X.yRot((float)(reduced?0:(p.started()+age)*.047)),1.42,OPERA_SILK,.98f);
                g.ring(a,.67,.045,GOLD,.9);
                g.trail(a,top,.075,YIKE_HD_STREAM,RED,.68);
            }
            case ARC -> {
                double arc=Math.toRadians(p.angle()),start=Math.atan2(dir.z,dir.x)-arc*.5;
                g.bladeArc(a,r,start,arc,.3,.11,TEAL,0xE7FAFF);
                if (p.angle()>100) g.bladeArc(a.add(0,.3,0),r*.93,start+arc,-arc,.21,-.16,GOLD,RED);
                if (!reduced) g.plane(a.add(dir.scale(r*.51)),side,dir,r*.71,r*.49,YIKE_HD_ARC,TEAL,.82);
            }
            case SEAL -> {
                g.ring(a,r,.056,RED,.98);
                g.decal(a.add(0,.02,0),r,YIKE_HD_RING,GOLD,.77);
                if (p.variant()>=6) for (int i=0;i<4;i++) {
                    Vec3 foot=circle(a,r,Math.PI*(.25+.5*i),0),top=foot.add(0,2.6,0);
                    g.rod(foot,top,.062,GOLD,RED,0x6A1425,.85);
                    if (!reduced) g.plane(top,side,UP,.23,.24,YIKE_HD_SPARK,GOLD,.72);
                }
            }
            case BURST,SHIELD -> {
                var at=a.add(0,.7,0);
                g.ring(a,r*(.54+.46*t),.048,GOLD,.76);
                g.plane(at,side,UP,r*.61,r*.61,YIKE_HD_IMPACT,RED,.76);
                if (p.variant()==0 && r>=1 && !reduced) {
                    for (int sign:new int[]{-1,1}) {
                        var tip=at.add(sign*r*(1-t)*.52,.24,sign*.06);
                        MODELS.appendOriented(parts,sign<0?"opera_wei_mask":"opera_zuo_mask",tip,UP,X,1.32,OPERA_SILK,g.fade);
                    }
                }
                if (!reduced) g.sparks(at,r,TEAL);
            }
            default -> {}
        }
        parts.addAll(g.result());
        return parts;
    }
}
