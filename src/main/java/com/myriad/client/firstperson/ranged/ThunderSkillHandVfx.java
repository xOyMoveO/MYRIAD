package com.myriad.client.firstperson.ranged;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.tianxing.ThunderFlipbook;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.joml.Matrix4f;
import static com.myriad.character.skills.tianxing.ThunderSwordKinematics.TIP;
import java.util.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;
import static com.myriad.network.payload.ThunderSkillViewPayload.*;

/** Bounded own-camera palm and physical blade-local lightning, reusing the native HD atlases. */
public final class ThunderSkillHandVfx {
    private static final Vec3 X=new Vec3(1,0,0),Y=new Vec3(0,1,0),Z=new Vec3(0,0,1);
    private ThunderSkillHandVfx(){}
    public static List<Quad> camera(ThunderSkillMotion.Frame f,double tick,boolean left){
        return camera(f, tick, left, ThunderSkillRig.sword(f,left), false);
    }
    public static List<Quad> camera(ThunderSkillMotion.Frame f,double tick,boolean left,Matrix4f sword,boolean reduced){
        if (reduced) tick = 0;
        var out=new ArrayList<Quad>();int action=f.action();double t=f.progress();
        if(action<0)return List.of();
        if(action==GROUND || action==ARC_READY || action==ARC_FIRE || action==SLASH_READY){
            var point=sword.transformPosition(new Vector3f(0,TIP,0));
            Vec3 tip=new Vec3(point.x,point.y,point.z);
            if (action != GROUND) {
                double power = action == ARC_FIRE ? 1-t : .45+.5*t;
                double size = reduced ? .08 : .16-.07*t;
                plane(out,tip,X,Y,size,size,THUNDER_PIXEL_CORONA,tick,0,power);
                return List.copyOf(out);
            }
            double fade=1-t*14/4;
            if(fade<=0)return List.of();
            Vec3 end=new Vec3(0,-1.62,tip.z-1.8);
            Vec3 axis=end.subtract(tip);
            if (!reduced) plane(out,tip.lerp(end,.5),axis.normalize(),axis.cross(Y).normalize(),axis.length()*.5,.058,
                    THUNDER_PIXEL_BOLT,tick,0,.85*fade);
            plane(out,tip,X,Y,.11,.11,THUNDER_PIXEL_CORONA,tick,1,fade);
            return List.copyOf(out);
        }
        var palm=ThunderSkillRig.main(f,left).transformPosition(new Vector3f(0,.12f,-.06f));
        var at=new Vec3(palm.x,palm.y,palm.z);
        if(action==ThunderSkillMotion.AIM||action==NINE_FIRE){
            double power=action==NINE_FIRE?1-t:t;
            double size=action==ThunderSkillMotion.AIM?.13:.17;
            plane(out,at,X,Y,size,size,THUNDER_PIXEL_CORONA,tick,0,power*.85);
            plane(out,at.add(0,0,-.015),X,Y,size*.48,size*.48,THUNDER_PIXEL_IMPACT,tick,3,power*.82);
            plane(out,at.add(0,0,-.025),X,Z,size*.78,size*.78,THUNDER_PIXEL_SEAL,tick,2,power*.65);
        }else if(action==GUARD){
            double power=Math.sin(Math.PI*t);var center=at;
            double angle=tick*.07;var r=new Vec3(Math.cos(angle),Math.sin(angle),0);var up=new Vec3(-Math.sin(angle),Math.cos(angle),0);
            plane(out,center,r,up,.17,.17,THUNDER_PIXEL_SEAL,tick,0,power*.88);
            plane(out,center.add(0,0,-.02),X,Y,.21,.21,THUNDER_PIXEL_CORONA,tick,3,power*.70);
        }else if(action==JUDGMENT_READY){
            plane(out,at,X,Y,.085,.085,THUNDER_PIXEL_IMPACT,tick,0,.75);
            plane(out,at.add(0,0,-.012),X,Y,.13,.13,THUNDER_PIXEL_CORONA,tick,3,.75);
        }
        return List.copyOf(out);
    }
    /** Model units relative to grip (8,8,8). Quillons sit just above the collar. */
    public static List<Quad> passive(int hits, boolean ready, double tick) {
        return passive(hits, ready, tick, false);
    }
    public static List<Quad> passive(int hits, boolean ready, double tick, boolean reduced) {
        if (hits <= 0 && !ready) return List.of();
        var out = new ArrayList<Quad>();
        if (ready) {
            for (double z : new double[]{-.012, .012}) {
                inlay(out, new Vec3(-.014, .251, z), new Vec3(-.006, 1.394, z),
                        new Vec3(.006, 1.394, z), new Vec3(.014, .251, z));
            }
        }
        for (int i = 0; i < Math.min(2, hits); i++) {
            double x = i == 0 ? -.104 : .104;
            double size = reduced ? .035 : .035 + .004 * Math.sin(tick * .45);
            for (double z : new double[]{-.025, .025}) {
                var at = new Vec3(x, .156, z);
                inlay(out, at.add(-size, 0, 0), at.add(0, size, 0), at.add(size, 0, 0), at.add(0, -size, 0));
            }
        }
        return List.copyOf(out);
    }

    private static void inlay(List<Quad> out, Vec3 a, Vec3 b, Vec3 c, Vec3 d) {
        out.add(new Quad(a, b, c, d, 0x67FAFF, 1));
        out.add(new Quad(d, c, b, a, 0x67FAFF, 1));
    }

    public static List<Quad> blade(ThunderSkillMotion.Frame f,double tick){
        if(f.action()!=SLASH_READY&&f.action()!=SLASH_FIRE&&f.action()!=JUDGMENT_READY&&f.action()!=JUDGMENT_FIRE)return List.of();
        var out=new ArrayList<Quad>();double alpha=.55+.35*(ThunderSkillMotion.ready(f.action())?f.progress():1-f.progress());
        double top=f.action()==JUDGMENT_READY?ThunderSkillRig.wipeHeight(f.progress()):1.15;
        double length=Math.max(.10,top-.06);var center=new Vec3(0,.06+length*.5,0);
        plane(out,center,Y,X,length*.5,.065,THUNDER_PIXEL_BOLT,tick,0,alpha);
        plane(out,center.add(0,0,.016),Y,Z,length*.5,.060,THUNDER_PIXEL_BOLT,tick,3,alpha*.75);
        for(int i=0;i<2;i++){
            double y=Math.min(top,.25+i*.45),angle=tick*.12+i;
            var r=new Vec3(Math.cos(angle),0,Math.sin(angle));var up=new Vec3(-Math.sin(angle),0,Math.cos(angle));
            plane(out,new Vec3(0,y,0),r,up,.105,.105,THUNDER_PIXEL_CORONA,tick,i*3,alpha*.82);
        }
        return List.copyOf(out);
    }
    private static void plane(List<Quad> out,Vec3 at,Vec3 r,Vec3 up,double w,double h,int material,double tick,int phase,double alpha){
        if(alpha<=0||out.size()>=48)return;
        var cell=ThunderFlipbook.loop(0,tick,phase,material==THUNDER_PIXEL_SEAL||material==THUNDER_PIXEL_CORONA);
        r=r.scale(w);up=up.scale(h);var a=at.subtract(r).subtract(up);var b=at.add(r).subtract(up);var c=at.add(r).add(up);var d=at.subtract(r).add(up);
        float opacity=(float)Math.clamp(alpha,0,1);
        out.add(new Quad(a,b,c,d,0xFFFFFF,opacity,material,false,cell.u0(),cell.u1(),cell.v0(),cell.v1()));
        out.add(new Quad(d,c,b,a,0xFFFFFF,opacity,material,true,cell.u0(),cell.u1(),cell.v0(),cell.v1()));
    }
}
