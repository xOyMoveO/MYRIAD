package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
import java.util.*;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Hard surfaces and the projected range markers share the server's clipped endpoints. */
public final class OrbitGeometry {
    private static final RosterProjectileModels MODELS=RosterProjectileModels.load("qinuo_mesh.json");
    private static final int CYAN=0x35D5FF, ORANGE=0xFF903D;
    private OrbitGeometry() {}
    public static List<Quad> build(AbilityVfxPayload p,float age,boolean reduced) {
        var g=new AbilityMeshBuilder(p,age,reduced,240);
        var parts=new ArrayList<Quad>();
        Vec3 a=p.from(),b=p.to(),dir=direction(a,b),side=side(dir),up=side.cross(dir).normalize();
        double r=p.radius(), time=p.started()+age;
        double phase=reduced?0:Math.sin(time*.21);
        switch(p.kind()) {
            case PILLAR -> {
                int id=(int)p.angle();
                String model=id==0?"falcon":id==1?"chongming":"core";
                if (reduced && id<2) model+="_far";
                Vec3 at=a.add(0,.034*phase,0);
                double size=r*1.42;
                Vec3 tip=at.add(dir.scale(MODELS.tipOffset(model,size)));
                if (id==2) MODELS.appendOriented(parts,model,tip,UP,X.yRot((float)(reduced?0:time*.05)),size,QINUO_METAL,1);
                else MODELS.append(parts,model,tip,dir,size,QINUO_METAL,1);
                if (r>.65) {
                    g.ring(a.add(0,-.94,0),r,.055,id==1?ORANGE:CYAN,.84);
                    g.line(a.add(0,-.88,0),a,side,.13,CYAN,.58);
                }
                if (!reduced) g.plane(tip,side,up,.18,.18,YIKE_HD_SPARK,id==1?ORANGE:CYAN,.6+.18*phase);
            }
            case FLIGHT -> {
                MODELS.append(parts,"slug",b,dir,.92,QINUO_METAL,1);
                g.trail(a,b,.09,YIKE_HD_STREAM,CYAN,.87);
                g.line(a.lerp(b,.15),b,UP,.035,0xEFFFFF,.95);
                if (!reduced) g.plane(b,side,up,.17,.17,YIKE_HD_SPARK,ORANGE,.8);
            }
            case WALL -> {
                Vec3 lo=a.add(0,-1.05,0), hi=b.add(0,2.5,0);
                g.quad(lo,b.add(0,-1.05,0),hi,a.add(0,2.5,0),CYAN,.21,0);
                g.line(lo,b.add(0,-1.05,0),UP,.08,CYAN,1);
                g.line(a.add(0,2.5,0),hi,UP,.06,ORANGE,.85);
                int n=Math.max(1,(int)Math.ceil(a.distanceTo(b)/2.5));
                for (int i=0;i<n;i++) g.plane(a.lerp(b,(i+.5)/n).add(0,.72,0),dir,UP,
                        a.distanceTo(b)/(2*n),1.75,YIKE_HD_SHIELD,CYAN,.68+.09*phase);
            }
            case BEAM,CHARGE,TRAIL -> {
                g.line(a,b,UP,Math.max(.025,r*.6),0xF9FFFF,.95);
                g.trail(a,b,Math.max(.07,r),YIKE_HD_STREAM,CYAN,.7);
                if (!reduced) g.plane(a.lerp(b,g.progress),side,up,.22,.22,YIKE_HD_RING,ORANGE,.9);
            }
            case ARC -> {
                double arc=Math.toRadians(p.angle());
                g.bladeArc(a,r,Math.atan2(dir.z,dir.x)-arc/2,arc,.42,.095,CYAN,ORANGE);
                if (!reduced) g.plane(a.add(dir.scale(r*.54)),side,dir,r*.78,r*.5,YIKE_HD_ARC,CYAN,.8);
            }
            case SHIELD -> {
                double lock=Math.clamp(p.angle()/100.0,0,1);
                g.ring(a,r*(1+.42*lock),.055,CYAN,.92);
                if (!reduced && lock<1) {
                    double y=.16+3.72*lock;
                    g.ring(a.add(0,y,0),r*(1.6-.38*lock),.04,ORANGE,.84);
                    for (int i=0;i<4;i++) {
                        Vec3 axis=X.yRot((float)(i*Math.PI/2+lock*2.4));
                        Vec3 point=a.add(axis.scale(r*1.45)).add(0,y,0);
                        g.plane(point,axis,UP,.19,.34,YIKE_HD_SPARK,CYAN,.88);
                        g.line(point.add(0,-.52,0),point,axis,.042,CYAN,.72);
                    }
                }
            }
            case SEAL,BURST -> {
                boolean warning=p.kind()==SEAL;
                double size=warning?r:r*(.38+.62*g.progress);
                g.ring(a,size,.055,warning?ORANGE:CYAN,1);
                g.decal(a.add(0,.03,0),size,YIKE_HD_RING,warning?ORANGE:CYAN,.84);
                if (!warning && !reduced) {
                    g.plane(a,side,UP,size,size,YIKE_HD_IMPACT,ORANGE,.84);
                    g.sparks(a,r,CYAN);
                }
            }
            default -> {}
        }
        parts.addAll(g.result());
        return parts;
    }
}
