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
    private static void dial(AbilityMeshBuilder g,Vec3 center,double radius,double angle,int cell,int color,double alpha) {
        Vec3 axis=X.yRot((float)angle);
        g.frame(center,axis,axis.cross(UP),radius,radius,ORBIT_DIAL,cell,color,alpha);
    }

    public static List<Quad> build(AbilityVfxPayload p,float age,boolean reduced) {
        var g=new AbilityMeshBuilder(p,age,reduced,240);
        var parts=new ArrayList<Quad>();
        Vec3 a=p.from(),b=p.to(),dir=direction(a,b),side=side(dir),up=side.cross(dir).normalize();
        double r=p.radius(), time=g.clock;
        int cell=reduced ? 0 : (int)(time*.5%4);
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
                    dial(g,a.add(0,-.94,0),r,0,cell,id==1?ORANGE:CYAN,.95);
                    g.line(a.add(0,-.88,0),a,side,.13,CYAN,.58);
                }
                if (!reduced) g.frame(tip,side,up,.14,.14,ORBIT_DIAL,cell,id==1?ORANGE:CYAN,.65+.16*phase);
            }
            case FLIGHT -> {
                double half=a.distanceTo(b)*.5;
                if (half<.001) break;
                Vec3 tip=a.lerp(b,Math.min(age,1));
                if (age<1) {
                    MODELS.append(parts,"slug",tip,dir,.92,QINUO_METAL,1);
                    if (!reduced) g.frame(tip,side,up,.16,.16,ORBIT_FLARE,cell,.74);
                }
                // Newly received rounds only paint behind the tip. Never cross the clipped end.
                double u=Math.min(age,1);
                if (u>0) {
                    Vec3 mid=a.lerp(tip,.5);
                    g.frame(mid,dir,side,half*u,.115,ORBIT_RAIL,cell,.97);
                    g.frame(mid,dir,up,half*u,.088,ORBIT_RAIL,cell+1,.93);
                }
            }
            case WALL -> {
                Vec3 lo=a.add(0,-1.05,0), hi=b.add(0,2.5,0);
                g.quad(lo,b.add(0,-1.05,0),hi,a.add(0,2.5,0),CYAN,.095,0);
                g.line(lo,b.add(0,-1.05,0),UP,.08,CYAN,1);
                g.line(a.add(0,2.5,0),hi,UP,.06,ORANGE,.85);
                int n=Math.max(1,(int)Math.ceil(a.distanceTo(b)/2.5));
                for (int i=0;i<n;i++) g.frame(a.lerp(b,(i+.5)/n).add(0,.725,0),dir,UP,
                        a.distanceTo(b)/(2*n),1.775,ORBIT_LATTICE,cell,.86);
            }
            case BEAM,CHARGE,TRAIL -> {
                boolean guide=p.personal() || r<=.055;
                double half=a.distanceTo(b)*.5;
                if (half<.001) break;
                Vec3 mid=a.lerp(b,.5);
                double width=guide?.067:Math.max(.15,r*1.45);
                g.frame(mid,dir,up,half,width,ORBIT_RAIL,cell,guide?.68:.99);
                g.frame(mid,dir,side,half,width*.78,ORBIT_RAIL,cell,guide?.65:.93);
                if(!reduced && !guide) {
                    double u=.12+.76*g.progress;
                    g.frame(a.lerp(b,u),side,up,width,width,ORBIT_DIAL,cell,ORANGE,.9);
                }
            }
            case ARC -> {
                double arc=Math.toRadians(p.angle());
                g.bladeArc(a,r,Math.atan2(dir.z,dir.x)-arc/2,arc,.42,.095,CYAN,ORANGE);
                if (!reduced) for (int i=-1;i<=1;i++) {
                    Vec3 axis=dir.yRot((float)(arc*.26*i));
                    g.frame(a.add(axis.scale(r*.55)),axis,side(axis),r*.42,r*.12,ORBIT_RAIL,cell,.82);
                }
            }
            case SHIELD -> {
                double lock=Math.clamp(p.angle()/100.0,0,1);
                dial(g,a.add(0,.04,0),r*(1+.42*lock),0,cell,CYAN,.92);
                if (!reduced && lock<1) {
                    double y=.16+3.72*lock;
                    dial(g,a.add(0,y,0),r*(1.6-.38*lock),lock,cell,ORANGE,.84);
                    for (int i=0;i<4;i++) {
                        Vec3 axis=X.yRot((float)(i*Math.PI/2+lock*2.4));
                        Vec3 point=a.add(axis.scale(r*1.45)).add(0,y,0);
                        g.frame(point,UP,axis,.34,.19,ORBIT_RAIL,cell,.88);
                        g.line(point.add(0,-.52,0),point,axis,.042,CYAN,.72);
                    }
                }
            }
            case SEAL -> {
                // The public, steadily lit outer edge is the exact footprint. Only its inner reticle contracts.
                boolean warning=p.angle()==359;
                Vec3 floor=a.add(0,.045,0);
                int tint=warning ? ORANGE : CYAN;
                g.ring(floor,r,Math.min(.05,r*.07),tint,.96);
                dial(g,floor.add(0,.012,0),r,0,cell,tint,.99);
                if(warning && !reduced)
                    dial(g,floor.add(0,.028,0),r*(.91-.69*g.progress),.5*g.progress,cell,0xFFF1B3,.86);
            }
            case BURST -> {
                double t=g.progress,open=1-Math.pow(1-t,3);
                int step=Math.min(3,(int)(4*t));
                if (p.angle()==360) {
                    // Salvo and mine bursts expand on the ground. A bullet contact never gets this ring.
                    double size=r*(.25+.75*open);
                    dial(g,a.add(0,.04,0),size,0,step,CYAN,.98);
                    if (!reduced) for (int i=0;i<6;i++) {
                        double theta=i*Math.PI/3;
                        Vec3 spoke=new Vec3(Math.cos(theta),0,Math.sin(theta));
                        Vec3 tip=a.add(spoke.scale(.68*size)).add(0,.13+.52*t,0);
                        g.frame(tip,spoke.add(0,.45,0),side(spoke),r*.29,.25,ORBIT_RAIL,step,.87*(1-t));
                    }
                } else {
                    a=a.subtract(dir.scale(p.variant()==0?.36:.045));
                }
                double size=Math.min(r,.85)*(.64+.61*open);
                g.frame(a,side,up,size,size,ORBIT_FLARE,step,.99);
                if (!reduced) {
                    g.frame(a,dir,up,size*.83,size*.78,ORBIT_FLARE,step,.79);
                    for (int i=0;i<3;i++) {
                        double angle=2*Math.PI*i/3+.28;
                        Vec3 axis=side.scale(Math.cos(angle)).add(up.scale(Math.sin(angle)));
                        Vec3 point=a.add(axis.scale(.71*size)).subtract(dir.scale(.17*t));
                        g.frame(point,axis,dir.cross(axis),.22,.07,ORBIT_RAIL,step,.94*(1-t));
                    }
                }
            }
            default -> {}
        }
        parts.addAll(g.result());
        return parts;
    }
}
