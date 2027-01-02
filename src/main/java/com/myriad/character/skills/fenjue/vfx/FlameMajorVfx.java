package com.myriad.character.skills.fenjue.vfx;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Authored translucent moving ground fire and vertical tongues; no solid colour fissure strips. */
public final class FlameMajorVfx {
    public static final int WARN_NORMAL = 359, WARN_RED = 358, WARN_OVERHEAT = 357;
    private static final Vec3 UP=new Vec3(0,1,0);
    private final AbilityVfxPayload p;private final double age,time,t,fade;private final boolean low;
    private final List<Quad> out=new ArrayList<>();
    private FlameMajorVfx(AbilityVfxPayload p,double age,boolean low){this.p=p;this.age=age;this.low=low;
        t=Math.clamp(age/p.life(),0,1);time=p.started()+age;
        // A refreshed shield has already ignited. Only its final tick fades.
        boolean armor = p.variant()==7 && p.kind()==SHIELD && p.anchor()==p.owner();
        fade=com.myriad.character.ability.AbilityVisualLifetime.selecting(p) ? 1 :
                armor ? Math.min(1,p.life()-age) : Math.min(1,(age+1)/2)*Math.min(1,(p.life()-age)/Math.min(8,p.life()*.35));}
    // Molten Cleave uses the slash slot as its visual host, with the standard radial burst angle.
    private static boolean cleave(AbilityVfxPayload p){
        return p.variant()==2 && p.kind()==BURST && p.angle()==360;
    }
    public static boolean owns(AbilityVfxPayload p){
        return p.theme()==2 && (cleave(p) || p.variant()>=4 && p.variant()<=7
                && (p.kind()==SEAL||p.kind()==BURST||p.kind()==CHARGE||p.kind()==SHIELD||p.kind()==TRAIL));
    }
    public static boolean persistent(AbilityVfxPayload p){return owns(p)&&p.variant()==6&&p.kind()==SEAL
            &&(p.angle()==WARN_NORMAL||p.angle()==WARN_RED||p.angle()==WARN_OVERHEAT);}
    public static List<Quad> build(AbilityVfxPayload p,float age,boolean low){
        if(!owns(p)||!p.valid()||age<0||age>=p.life())return List.of();var g=new FlameMajorVfx(p,age,low);g.draw();return List.copyOf(g.out);}
    public static int sceneLight(int light,boolean ground){
        // Keep the actual sky channel. Coals radiate less than the open flame above them.
        return (light & 0xF00000) | (Math.max((light >> 4) & 15, ground ? 8 : 12) << 4);
    }
    private void quad(Vec3 a,Vec3 b,Vec3 c,Vec3 d,int color,double opacity,int material,float u0,float u1,float v0,float v1){
        float alpha=(float)Math.clamp(opacity*fade,0,1);if(alpha<=0||out.size()>=(low?80:192))return;
        out.add(new Quad(a,b,c,d,color,alpha,material,false,u0,u1,v0,v1));
    }
    public static void fire(List<Quad> out,Vec3 feet,Vec3 across,double w,double h,double time,double opacity,int budget){
        // One hard-edged frame per face. The animation supplies the curl without warping the grid.
        var cell=FlameFlipbook.loop(0,time,0);
        float alpha=(float)Math.clamp(opacity*1.22,0,1);
        if(alpha<=.002||out.size()+2>budget)return;
        Vec3 r=across.normalize().scale(w),u=UP.scale(h);
        var a=feet.subtract(r);var b=feet.add(r);
        var c=b.add(u);var d=a.add(u);
        out.add(new Quad(a,b,c,d,0xFFFFFF,alpha,FENJUE_HD_FIRE,false,cell.u0(),cell.u1(),cell.v0(),cell.v1()));
        out.add(new Quad(d,c,b,a,0xFFFFFF,alpha,FENJUE_HD_FIRE,true,cell.u0(),cell.u1(),cell.v0(),cell.v1()));
    }
    private void flame(Vec3 feet,double size,int index,double opacity){
        double a=index*2.399;Vec3 across=new Vec3(Math.cos(a),0,Math.sin(a));
        double flicker=.94+.06*Math.sin(time*.53+index*1.9);
        double height=size*flicker*(.65+.35*fade);
        if(p.kind()!=SHIELD && p.kind()!=TRAIL){
            FlameGroundFlipbook.pool(out,feet,Math.min(.72,.18+size*.46),time,opacity*fade,low?80:192);
            feet=feet.add(0,-height*.128,0);
        }
        fire(out,feet,across,size*.54,height*1.28,time+index*5,opacity*fade,low?80:192);
        // Shorter cross flame lights the root without duplicating the tall silhouette.
        if(!low)fire(out,feet,across.cross(UP),size*.45,height*.83,time+index*5+4,opacity*.77*fade,192);
    }
    /** One double-sided pixel shard. Use the same bright texel as the dao rim. */
    static void spark(List<Quad> out,Vec3 head,Vec3 tail,Vec3 width,double alpha,boolean gold){
        if(alpha<.01 || out.size()>190)return;
        float u0=16.25f/FlameFlipbook.WIDTH, u1=16.75f/FlameFlipbook.WIDTH;
        float v0=16.25f/FlameFlipbook.HEIGHT, v1=16.75f/FlameFlipbook.HEIGHT;
        var a=tail.subtract(width);var b=tail.add(width);
        var c=head.add(width);var d=head.subtract(width);
        int tint=gold?0xFFFFD0:0xFF862D;
        float opacity=(float)Math.min(alpha,1);
        out.add(new Quad(a,b,c,d,tint,opacity,FENJUE_PIXEL_STREAM,false,u0,u1,v0,v1));
        out.add(new Quad(d,c,b,a,tint,opacity,FENJUE_PIXEL_STREAM,true,u0,u1,v0,v1));
    }

    // Projectiles follow short ballistic arcs. Scatter after the initial flash, never during aim.
    private void spray(double radius,boolean heavy){
        if(low)return;
        int count=heavy?18:22;
        for(int i=0;i<count;i++){
            double u=(t-.025*(i%5))*(1.03+.09*(i%3));
            if(u<=0||u>=1)continue;
            double angle=i*2.399+p.instance()*.17;
            double peak=(heavy?.39:.94)*(1+.24*(i%4));
            double reach=radius*(.56+.11*(i%4));
            double last=Math.max(0,u-.065);
            Vec3 head=at(reach*(.16+.84*u),angle).add(0,.12+4*peak*u*(1-u),0);
            Vec3 tail=at(reach*(.16+.84*last),angle).add(0,.12+4*peak*last*(1-last),0);
            Vec3 width=new Vec3(-Math.sin(angle),0,Math.cos(angle)).scale(.026+.009*(i%3));
            spark(out,head,tail,width,fade*Math.min(1,4*(1-u)),u<.48);
        }
    }

    // Drift off individual vents or orbit around the armour. Stagger births on a shared clock.
    private void cinders(double radius,int count,boolean orbit){
        if(low)return;
        for(int i=0;i<count;i++){
            double phase=time/20+i*.618034;
            double u=phase-Math.floor(phase);
            double angle=i*2.399+(orbit?time*.11:.38*Math.sin(6*u+i));
            double r=radius*(orbit?.91+.11*Math.sin(i+u*5):p.variant()==4?.97:Math.sqrt((i+.5)/count));
            double height=.12+u*(1.18+.29*(i%4));
            Vec3 head=at(r,angle).add(0,height,0);
            Vec3 tail=at(r,angle-(orbit?.13:.016)).add(0,height-.068-.025*(i%3),0);
            Vec3 width=new Vec3(Math.cos(angle),0,Math.sin(angle)).scale(.028+.011*(i%3));
            spark(out,head,tail,width,fade*Math.min(1,5*Math.min(u,1-u)),u<.63);
        }
    }

    private Vec3 at(double r,double a){return p.from().add(Math.cos(a)*r,0,Math.sin(a)*r);}
    private void line(Vec3 a,Vec3 b,double width,double alpha,int color,boolean ground){
        var side=b.subtract(a).cross(UP);if(side.lengthSqr()<1E-8)return;side=side.normalize().scale(width*.5);
        // Sample the white centre of vanilla glow, not its tiny plus-shaped silhouette stretched across a long fissure.
        quad(a.subtract(side),a.add(side),b.add(side),b.subtract(side),color,alpha,ground?FENJUE_GROUND:0,.375f,.625f,.375f,.625f);
    }
    private void rim(double radius,double alpha){
        int segments=low?16:32;
        for(int i=0;i<segments;i++){
            double a=i*Math.PI*2/segments,b=(i+.76)*Math.PI*2/segments;
            line(at(radius,a),at(radius,b),.065,Math.min(.95,alpha*1.55),i%4==0?0xFFF0AD:0xFFB64E,true);
        }
    }
    private void flow(double radius,double alpha,boolean ring){
        FlameGroundFlipbook.add(out,p.from(),radius,time,(float)(alpha*fade),ring?FENJUE_FLOW_RING:FENJUE_FLOW_FIELD,low,low?80:192);
    }
    private void draw(){
        double r=Math.max(.1,p.radius());
        int signal=(int)Math.round(p.angle());
        boolean warning=p.kind()==SEAL&&(signal==WARN_NORMAL||signal==WARN_RED||signal==WARN_OVERHEAT);
        if(p.personal()){rim(r,.66);return;}
        if(warning){
            flow(r,signal==WARN_OVERHEAT?.97:signal==WARN_RED?.89:.78,true);
            if(signal==WARN_RED&&p.variant()==5){
                flow(Math.min(r,com.myriad.character.skills.fenjue.FlameBurstSkill.INNER_SLOW_RADIUS),.62,true);
            }else if(signal==WARN_RED&&p.variant()==6){
                flow(r*.58,.48,true);
            }else if(signal==WARN_OVERHEAT&&p.variant()==6){
                flow(r*.55,.64,true);
                if(!low)flow(r*.28,.55,true);
            }
            return;
        }
        if(p.kind()==TRAIL){flame(p.from(),.48*(1-.64*t),0,.65);return;}
        if(p.kind()==CHARGE){
            boolean redCharge=p.angle()>=1&&p.angle()<300;
            flow(Math.min(r,redCharge?1.9:1.5),redCharge?.62:.46,false);
            cinders(redCharge?1.05:.78,14,true);
            for(int i=0;i<(low?3:5);i++){double a=i*2.399+time*.08;
                double draw=.5+.5*Math.cos(time*.28+i);
                flame(at(.38+draw*(redCharge?.62:.45),a),(.72-.31*draw)*(redCharge?1:.78),i,.74);}return;
        }
        if(p.kind()==SHIELD){
            boolean locked=p.angle()>=1&&p.angle()<300;
            flow(locked?1.25:.9,locked?.66:.48,true);
            if(locked&&!low)flow(.75,.52,false);
            cinders(locked?.78:.65,locked?18:12,true);
            int flames=low?(locked?4:3):(locked?6:5);
            for(int i=0;i<flames;i++){double a=i*Math.PI*2/flames+time*.052;
                double lift=.5+.5*Math.sin(a*2+time*.11);
                flame(at(locked?.64:.54,a).add(0,.06+.72*lift,0),(.80-.29*lift)*(locked?1.15:1),i,locked?.81:.68);}return;
        }
        if(cleave(p)){
            // Keep the struck body's silhouette clear: the shock runs along the floor.
            double reach=r*(.28+.72*FlameSkillEase.out(t));
            flow(reach,.84*(1-t),true);
            spray(r,true);
            for(int i=0;i<(low?4:8);i++){
                double angle=i*2.399;
                flame(at(reach*(.58+.20*Math.sin(angle)),angle),(.56+.18*Math.cos(i))*(1-.64*t),i,.8*(1-t));
            }
            return;
        }
        if(p.kind()==BURST){
            double reach=r*(.20+.80*FlameSkillEase.out(t));
            flow(reach,.95*(1-t*.66),true);
            // Smaller inner tile grid leaves space for the moving front even on overheat.
            FlameGroundFlipbook.add(out,p.from(),reach*.84,time,(float)(.66*fade*(1-t)),FENJUE_FLOW_FIELD,true,low?80:192);
            if(!low && (signal==WARN_OVERHEAT||signal==WARN_RED)){
                boolean hot=signal==WARN_OVERHEAT;
                FlameGroundFlipbook.add(out,p.from(),reach*(hot?.88:.65),time,
                        (float)(fade*(hot?.72:.64)*(1-t*.55)),FENJUE_FLOW_RING,true,192);
            }
            spray(r,false);
            for(int i=0;i<(low?4:9);i++) {
                double wave=.83+.1*Math.cos(i*3.7);
                flame(at(reach*wave,i*2.399),Math.min(1.45,.42+r*.17)*(1-t*.75),i,.87*(1-t*.76));
            }
            return;
        }
        // A small transient seal complements impact; the persistent cage/sea owns the full area.
        if(p.life()<20){flow(Math.min(r,1.8),.25,false);return;}
        boolean cage=p.variant()==4;
        flow(r,cage?.93:.81,cage);
        int count=cage?(low?8:18):(low?7:20);
        for(int i=0;i<count;i++){
            // The cage stands upright on the boundary. The sea vents in staggered patches.
            double angle=cage?2*Math.PI*i/count:i*2.399;
            double radius=cage?r*.955:r*Math.sqrt((i+.55)/count)*.91;
            double pulse=.5+.5*Math.sin(time*.22+i*1.7);
            double size=cage?(i%2==0?1.50:.78)*(.88+.25*pulse):.36+.69*pulse;
            flame(at(radius,angle),size,i,cage?.83:.54+.27*pulse);
        }
        cinders(r*.96,cage?18:14,false);
    }
    private static final class FlameSkillEase {static double out(double t){return 1-Math.pow(1-t,3);}}
}
