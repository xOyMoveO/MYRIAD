package com.myriad.character.skills.yingxiao;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Authored ash-gray sprite layers with real depth separation, never a generic voxel projectile. */
public final class NightVfxGeometry {
    public static net.minecraft.world.phys.AABB bounds(AbilityVfxPayload p) {
        return new net.minecraft.world.phys.AABB(p.from(),p.to()).inflate(Math.max(2.6,p.radius()*1.85+.4));
    }
    /** Persistent planar trajectory wake for Shadow Dagger (Q) flights so the full 3D path reads crisply. */
    public static AbilityVfxPayload wakeForFlight(AbilityVfxPayload p) {
        if(p.theme()!=0||p.kind()!=FLIGHT||p.variant()!=2||p.instance()<=0
                ||p.from().distanceToSqr(p.to())<1E-8)return null;
        int wakeLife=p.angle()==NightVisuals.REMNANT?5:7;
        return new AbilityVfxPayload(p.owner(),-1,0,p.variant(),TRAIL,
                p.from(),p.to(),p.radius(),p.angle(),wakeLife,p.started(),false);
    }
    private static final Vec3 UP=new Vec3(0,1,0),X=new Vec3(1,0,0),Z=new Vec3(0,0,1);
    private static final int WHITE=0xFFFFFF,ASH=0xB8B8B8,SILVER=0xD8D8D8;
    private final List<Quad> out=new ArrayList<>();
    private final AbilityVfxPayload p;
    private final double age,progress,phase;
    private final float fade;
    private final boolean low;
    private NightVfxGeometry(AbilityVfxPayload p,float age,boolean low) {
        this.p=p;this.age=age;this.low=low;progress=Math.clamp(age/p.life(),0,1);
        // 10 turns per cycle keep the half- and fifth-speed layers continuous too.
        phase=(Math.floorMod(p.started(),900)+age)*Math.PI/45;
        boolean renewed=p.kind()==SEAL && (markTicks(p)>0 || (p.personal() && p.variant()==5
                && p.angle()>=NightVisuals.REGULAR && p.angle()<=NightVisuals.REMNANT));
        fade=renewed?1:(float)Math.min(1,(p.life()-age)/Math.max(1,p.life()*.3));
    }
    public static List<Quad> build(AbilityVfxPayload p,float age,boolean low) {
        if(!p.valid()||age<0||age>=p.life())return List.of();
        var g=new NightVfxGeometry(p,age,low);g.draw();return List.copyOf(g.out);
    }
    private static Vec3 side(Vec3 d) {var s=d.cross(UP);return s.lengthSqr()<1E-8?X:s.normalize();}
    private void plane(Vec3 at,Vec3 right,Vec3 up,double width,double height,int material,int tint,double alpha,int offset,boolean once) {
        if(out.size()+2>(low?80:192)||alpha<=0||width<=0||height<=0)return;
        var cell=once?NightFlipbook.once(progress):NightFlipbook.loop(material,p.started(),age,offset);
        var r=right.normalize().scale(width);var u=up.normalize().scale(height);
        var a=at.subtract(r).subtract(u);var b=at.add(r).subtract(u);var c=at.add(r).add(u);var d=at.subtract(r).add(u);
        float opacity=(float)Math.clamp(alpha*fade,0,1);if(opacity<=0)return;
        out.add(new Quad(a,b,c,d,tint,opacity,material,false,cell.u0(),cell.u1(),cell.v0(),cell.v1()));
        out.add(new Quad(d,c,b,a,tint,opacity,material,true,cell.u0(),cell.u1(),cell.v0(),cell.v1()));
    }
    private void smoke(Vec3 at,double size,double angle,double alpha,int offset) {
        var r=new Vec3(Math.cos(angle),0,Math.sin(angle));
        plane(at,r,UP,size,size*.8,NIGHT_GRAY_SMOKE,WHITE,alpha,offset,false);
        if(!low)plane(at.add(0,.035,0),r.cross(UP),UP,size*.78,size*.66,NIGHT_GRAY_SMOKE,ASH,alpha*.58,offset+3,false);
    }
    /** The sprite's convex leading side is +U: map +U to travel, not to the plane normal. */
    private void slash(Vec3 at,Vec3 forward,double size,double roll,double alpha) {
        var s=side(forward);var v=s.cross(forward).normalize();
        var across=v.scale(Math.cos(roll)).add(s.scale(Math.sin(roll)));
        double sweep=1-Math.pow(1-progress,3);
        Vec3 edge=at.add(forward.scale(size*(sweep-.5)*.48));
        plane(edge,forward,across,size,size*.91,NIGHT_GRAY_SLASH,WHITE,alpha,0,true);
        var crossed=v.scale(-Math.sin(roll)).add(s.scale(Math.cos(roll)));
        plane(edge.subtract(forward.scale(.14*size)),forward,crossed,size*.68,size*.53,
                NIGHT_GRAY_SLASH,SILVER,alpha*.69,0,true);
        if(!low) {
            var heel=edge.subtract(forward.scale(size*.44)).subtract(across.scale(size*.5));
            wake(heel,edge.add(across.scale(size*.45)),size*.14,alpha*.73*(1-progress));
        }
    }
    private void wake(Vec3 from,Vec3 to,double width,double alpha) {
        var delta=to.subtract(from);if(delta.lengthSqr()<1E-8)return;
        var f=delta.normalize();var s=side(f);var u=s.cross(f).normalize();
        // The leading edge is pinned. Old segments retract from the tail.
        double decay=p.kind()==FLIGHT?Math.max(0,age-1)/Math.max(1,p.life()-1):progress;
        double length=delta.length()*.5*(1-.76*decay*decay);
        var at=to.subtract(f.scale(length));
        plane(at,f,s,length,width,NIGHT_GRAY_WAKE,WHITE,alpha,0,false);
        plane(at,f,u,length,width*.94,NIGHT_GRAY_WAKE,SILVER,alpha*.92,2,false);
        if(!low) {
            var glint=from.lerp(to,.28+.54*decay);
            plane(glint,f,s.add(u),length*.24,width*.28,NIGHT_GRAY_WAKE,SILVER,
                    alpha*.67*(1-decay),0,false);
        }
    }
    private void blade(Vec3 tip,Vec3 forward,double roll,double size,double alpha) {
        var s=side(forward);var v=s.cross(forward).normalize();
        var across=s.scale(Math.cos(roll)).add(v.scale(Math.sin(roll)));
        var perpendicular=across.cross(forward).normalize();
        var center=tip.subtract(forward.scale(.61*size));
        plane(center,forward,across,.76*size,.37*size,NIGHT_GRAY_BLADE,WHITE,alpha,0,false);
        plane(center.add(across.scale(.015)),forward,perpendicular,.76*size,.25*size,NIGHT_GRAY_BLADE,ASH,alpha*.8,0,false);
    }
    private void seal(Vec3 at,double size,double alpha,boolean warning) {
        var r=new Vec3(Math.cos(phase*.2),0,Math.sin(phase*.2));var u=r.cross(UP);
        // Outer ink line sits at 99px from the centre of the 256px cell.
        double extent=size*128/99;
        plane(at,r,u,extent,extent,NIGHT_GRAY_SEAL,WHITE,alpha,0,false);
        if(!low&&!warning)smoke(at.add(0,.12,0),size*.45,phase,alpha*.42,3);
    }
    private void impact(Vec3 at,Vec3 forward,double size,double alpha) {
        var s=side(forward);var v=s.cross(forward).normalize();
        double flash=1-Math.min(1,progress*2);
        plane(at,s,v,size,size,NIGHT_GRAY_IMPACT,WHITE,alpha,0,true);
        plane(at,forward,v,size*.88,size*.88,NIGHT_GRAY_IMPACT,SILVER,alpha*.76,0,true);
        if(!low) {
            plane(at,v.add(s),forward,size*.88,size*.19,NIGHT_GRAY_WAKE,WHITE,alpha*flash,0,true);
            double ripple=size*(.19+.8*Math.sqrt(progress));
            plane(at.add(forward.scale(.06)),s,v,ripple,ripple,NIGHT_GRAY_SEAL,SILVER,
                    alpha*.62*Math.sin(Math.PI*progress),0,false);
        }
        smoke(at.add(0,.24*progress,0),size*(.28+.53*progress),phase,alpha*.54*(1-flash),3);
    }
    private void spin(Vec3 at,double radius) {
        double turn=Math.PI*(1-Math.pow(1-progress,2));
        for(int sign:new int[]{-1,1}) {
            double a=turn+(sign<0?Math.PI:0);
            // Unroll one wake across the entire swept arc, sharing the two edge vertices.
            var cell=NightFlipbook.loop(NIGHT_GRAY_WAKE,p.started(),age,0);
            Vec3 last=at,edge=UP;
            int steps=low?6:12;
            float u0=cell.u0();
            for(int i=0;i<=steps;i++) {
                double t=i/(double)steps,angle=a-(1-t)*Math.min(2.4,.35+turn);
                var radial=new Vec3(Math.cos(angle),0,Math.sin(angle));
                var point=at.add(radial.scale(radius*(.61+.39*t))).add(0,sign*(.32*t-.16),0);
                var nextEdge=radial.scale(Math.min(.68,radius*.32)).add(0,.62*sign,0).scale(.75+.25*t);
                float u1=(float)(cell.u0()+(cell.u1()-cell.u0())*t);
                if(i>0) {
                    var v0=last.subtract(edge);var v1=point.subtract(nextEdge);
                    var v2=point.add(nextEdge);var v3=last.add(edge);
                    float opacity=(float)((.45+.55*t)*fade);
                    out.add(new Quad(v0,v1,v2,v3,WHITE,opacity,NIGHT_GRAY_WAKE,false,u0,u1,cell.v0(),cell.v1()));
                    out.add(new Quad(v3,v2,v1,v0,WHITE,opacity,NIGHT_GRAY_WAKE,true,u0,u1,cell.v0(),cell.v1()));
                }
                last=point;edge=nextEdge;u0=u1;
            }
            var tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
            blade(last,tangent,.85,.83,.96);
            if(!low)plane(last,tangent,UP.add(edge),.55,.49,NIGHT_GRAY_SLASH,WHITE,.94,0,true);
        }
    }
    private void fragments(Vec3 at,Vec3 f,double size,int count) {
        var s=side(f);var v=s.cross(f).normalize();
        for(int i=0;i<(low?Math.min(count,2):count);i++) {
            double angle=i*2.399963+phase*.2,spread=size*(.25+.75*progress);
            var point=at.add(s.scale(Math.cos(angle)*spread)).add(v.scale(Math.sin(angle)*spread));
            var ray=point.subtract(at).normalize();
            plane(point,ray,f,.16*(1-progress),.07,NIGHT_GRAY_BLADE,SILVER,.8*(1-progress),i,false);
        }
    }
    // A SEAL stage carries whole remaining ticks and an exact binary fraction for 0..12 store notches.
    public static float markSignal(int ticks, float pending) {
        int notches = Math.clamp((int)Math.ceil(pending / 50), 0, 12);
        return 100 + ticks + notches / 16f;
    }
    public static int markTicks(AbilityVfxPayload p) {
        return p.theme()==0 && p.variant()==6 && p.kind()==SEAL && p.anchor()>=0
                && p.angle()>=101 && p.angle()<161 ? (int)p.angle()-100 : 0;
    }
    private void deathClock(Vec3 at, double radius, int ticks) {
        double left=Math.max(0,ticks-age)/DeathMark.DURATION_TICKS;
        int stored=Math.round((p.angle()-(int)p.angle())*16);
        int count=low?12:24;
        for(int i=0;i<count*left;i++) {
            double a=i*2*Math.PI/count;
            Vec3 radial=new Vec3(Math.sin(a),0,-Math.cos(a));
            Vec3 tangent=radial.cross(UP);
            double part=Math.min(1,count*left-i);
            plane(at.add(radial.scale(radius)).add(0,.07,0),tangent,radial,
                    radius*Math.PI/count*part,.105,NIGHT_GRAY_BLADE,left<.34?WHITE:SILVER,.98,0,false);
        }
        for(int i=0;i<stored;i++) {
            double a=i*Math.PI/6;
            Vec3 radial=new Vec3(Math.sin(a),0,-Math.cos(a));
            plane(at.add(radial.scale(radius*.64)).add(0,.11,0),radial,radial.cross(UP),
                    .135,.075,NIGHT_GRAY_BLADE,WHITE,1,0,false);
        }
        // Two opposed ticks rise toward the waist on the last beat, below the health bar.
        for(int sign:new int[]{-1,1}) {
            Vec3 tip=at.add(sign*radius*.78,.48+.3*(1-left),0);
            blade(tip,UP.scale(-1),.35,.46,.85);
        }
    }

    private void draw() {
        var at=p.from();var end=p.to();var delta=end.subtract(at);
        var f=delta.lengthSqr()<1E-8?Z:delta.normalize();var s=side(f);
        double r=Math.max(.08,p.radius());
        if(p.kind()==ARC&&p.angle()>=NightBasicVisuals.STAB&&p.angle()<=NightBasicVisuals.CUT){
            basicSwing(at,f);return;
        }
        if(p.kind()==BURST&&p.angle()==NightBasicVisuals.HIT){
            // A basic hit is already near the struck surface. Peel two ash strips out of the split.
            Vec3 point=at.subtract(f.scale(.13));
            Vec3 up=s.cross(f).normalize();
            double open=1-Math.pow(1-progress,3);
            impact(point,f,.55*(1-progress*.30),.97);
            for (int sign:new int[]{-1,1}) {
                Vec3 along=s.scale(sign*.73).add(up.scale(sign*.68));
                Vec3 endPoint=point.add(along.scale(.24+.43*open)).subtract(f.scale(.12*open));
                Vec3 across=f.cross(along).normalize();
                plane(endPoint,along,across,.32,.086,NIGHT_GRAY_WAKE,WHITE,.92*(1-progress),0,true);
                if(!low)plane(endPoint.add(across.scale(.09)),along,across.add(f),
                        .23,.11,NIGHT_GRAY_BLADE,SILVER,.82*(1-progress),sign+1,false);
            }
            fragments(point,f,.48,3);return;
        }
        switch(p.kind()) {
            case FLIGHT -> {
                if(delta.lengthSqr()<1E-8)return;
                var tip=at.lerp(end,Math.clamp(age,0,1));
                if (p.angle()==NightVisuals.REGULAR || p.angle()==NightVisuals.ULTIMATE) {
                    // Twin wisps frame the needle with a crisp converging centre trajectory core.
                    boolean ult=p.angle()==NightVisuals.ULTIMATE;
                    wake(at.subtract(f.scale(ult?1.10:.78)),tip,ult?.19:.15,.98);
                    for (int sign : new int[]{-1,1}) {
                        Vec3 sideOff=s.scale(sign*.19);
                        wake(at.subtract(f.scale(ult?.88:.68)).add(sideOff),tip.add(sideOff),.16,.92);
                    }
                } else if(p.angle()==NightVisuals.REMNANT) {
                    wake(at.subtract(f.scale(.48)),tip,.30,.84);
                    wake(at.subtract(f.scale(.24)),tip,.13,.94);
                } else {
                    // Main Shadow Dagger: high-contrast silver core rail + wide outer shadow sheath + speed lines.
                    wake(at.subtract(f.scale(1.10)),tip,.68,.92);
                    wake(at.subtract(f.scale(.55)),tip,.24,1.0);
                    if(!low)for(int sign:new int[]{-1,1}){
                        Vec3 sideOffset=s.scale(sign*.14);
                        wake(at.subtract(f.scale(.78)).add(sideOffset),tip.add(sideOffset),.10,.86);
                    }
                }
                // One packet is one tick of travel. Old frames fade as smoke, never park a knife.
                if(age<1){
                    if(p.variant()==2)NightNeedleModel.append(out,tip,f,low,fade);
                    else blade(tip,f,.25+phase*.2,1,.98);
                }
                if(!low)for(int i=0;i<3;i++)smoke(tip.subtract(f.scale(.72+i*.38)),.24+i*.05,phase+i,.38-i*.06,i*2);
            }
            case TRAIL,BEAM -> {
                if(delta.lengthSqr()<1E-8)return;
                if(p.kind()==TRAIL&&p.variant()==2){daggerTrajectory(at,end,f,s);return;}
                wake(at,end,p.kind()==TRAIL?.78:.34,.94);
                if(p.kind()==TRAIL&&!low) {
                    var lifted=at.add(0,.58*(1-progress),0);
                    wake(lifted,end.add(0,.28,0),.33,.86*(1-progress));
                }
                smoke(at,.36,phase,.56,0);
                if(!low)smoke(at.lerp(end,.52),.29,phase+1,.44,3);
                if(p.kind()==TRAIL) {
                    // Broken silhouettes stay below head height, leaving the caster's view open.
                    smoke(at.add(0,.12,0),.34,phase,.6,2);
                    if(!low)smoke(at.add(0,.55,0),.2,phase+1,.42,5);
                    slash(end,f,p.variant()==6?.55:.34,.7,.72);
                }
            }
            case ARC -> {
                if(p.angle()==360){spin(at,r);return;}
                var centre=at.add(f.scale(r*.28));
                slash(centre,f,r*.95,(p.variant()%2==0?.6:-.6)-progress*.28,.98);
                if(!low){smoke(centre.subtract(f.scale(r*.2)),r*.35,phase,.48,3);fragments(centre,f,r*.65,3);}
            }
            case BURST -> {
                if (p.angle()==NightVisuals.BACKSTAB) {
                    Vec3 point=at.add(0,.92,0).add(f.scale(.36));
                    slash(point,f.scale(-1),.49,.83,.98);
                    plane(point,s,UP,.31,.36,NIGHT_GRAY_IMPACT,WHITE,.9,0,true);
                    return;
                }
                if (p.angle()==NightVisuals.ISOLATED || p.angle()==NightVisuals.ISOLATED_CLONE) {
                    boolean echo=p.angle()==NightVisuals.ISOLATED_CLONE;
                    Vec3 point=at.add(0,.68,0).add(f.scale(.32));
                    for(int sign:new int[]{-1,1}) {
                        Vec3 offset=s.scale(sign*(.36-.23*progress));
                        blade(point.add(offset),s.scale(-sign),echo?1.2:.4,echo?.35:.49,.94);
                    }
                    seal(at.add(0,.05,0),.53,.87,true);
                    return;
                }
                if(p.angle()==1) {smoke(at,.28+progress*.23,phase,.67,3);return;}
                if(p.variant()==3) {
                    // Start at the feet, then draw the veil up into the vanishing silhouette.
                    double spread=.58-.41*progress;
                    int count=low?3:5;
                    for(int i=0;i<count;i++) {
                        double a=i*Math.TAU/count+progress*1.75;
                        var radial=new Vec3(Math.cos(a),0,Math.sin(a));
                        var wisp=at.add(radial.scale(spread)).add(0,.2+progress*.68+.13*(i%3),0);
                        plane(wisp,radial.cross(UP),UP.subtract(radial.scale(.37)),.72,.94,
                                NIGHT_GRAY_SMOKE,WHITE,.87,i,false);
                        if(!low&&i%2==0) {
                            var foot=at.add(radial.scale(.64)).add(0,-.22,0);
                            var crest=wisp.add(0,.46,0).subtract(radial.scale(.18));
                            plane(foot.lerp(crest,.5),crest.subtract(foot),radial.cross(UP),
                                    crest.distanceTo(foot)*.55,.39,NIGHT_GRAY_WAKE,SILVER,.82*(1-progress),i,false);
                        }
                    }
                    seal(at.add(0,-.23,0),.77-.35*progress,.87,true);
                } else {
                    var centre=at.add(0,.22,0);
                    impact(centre,f,.48+r*.28,.98);
                    slash(centre.add(f.scale(.035)),f,.4+r*.25,-.65,.76);
                    fragments(centre,f,.65+r*.25,5);
                }
            }
            case SEAL -> {
                int ticks=markTicks(p);
                if(ticks>0) { deathClock(at,r,ticks); return; }
                if(p.angle()==NightVisuals.SPIN) {
                    seal(at,r,.98,true);
                    if(!low)smoke(at.add(0,.18,0),r*.4,phase,.42,0);
                    return;
                }
                if(p.variant()==3 && p.angle()==NightVisuals.REVEAL) {
                    seal(at,r*(1-progress*.72),.92,true);
                    smoke(at.add(0,.6*progress,0),.3,phase,.55,1);
                    return;
                }
                if (p.personal() && p.variant()==5 && p.angle()>=NightVisuals.REGULAR && p.angle()<=NightVisuals.REMNANT) {
                    int count=p.angle()==NightVisuals.ULTIMATE?3:p.angle()==NightVisuals.REGULAR?2:1;
                    if(count>1)seal(at,r,.86,true);
                    for(int i=0;i<count;i++) {
                        double a=i*Math.PI*2/count+phase*.5;
                        Vec3 spoke=f.scale(Math.cos(a)).add(s.scale(Math.sin(a)));
                        blade(at.add(0,.05,0).add(spoke.scale(.10)),spoke.scale(-1),0,.52,.96);
                    }
                    if(!low)smoke(at.add(0,.36,0),.28,phase,.42,1);
                    return;
                }
                boolean warning=p.personal()||p.angle()==359;
                seal(at,r,warning?.95:.9,warning);
                if(warning)return;
                if(p.variant()==5) {
                    smoke(at.add(0,.32,0),.35,phase,.52,2);
                    plane(at.add(0,.65,0),s,UP,.24,.36,NIGHT_GRAY_SEAL,WHITE,.66,2,false);
                    if(!low)smoke(at.add(0,.88,0),.18,phase+1,.4,5);
                } else if(p.variant()==6) {
                    slash(at.add(0,.55,0),f,.52,.65,.86);
                    if(!low)slash(at.add(0,.58,0),f,.45,-.65,.7);
                } else if(!low)smoke(at.add(0,.1,0),Math.min(.4,r*.4),phase,.32,4);
            }
            case CHARGE -> {
                var c=at.add(0,.72,0);double pull=1-progress;
                seal(at,.58+pull*.25,.8,false);
                for(int i=0;i<(low?2:4);i++) {
                    double a=i*Math.PI*.5+phase;
                    var start=c.add(Math.cos(a)*(.28+pull*.55),Math.sin(a)*.12,Math.sin(a)*(.28+pull*.55));
                    wake(start,c,.11,.74);
                    if(!low)smoke(start,.23,a,.4,i*2);
                }
                blade(c.add(f.scale(.6)),f,.35,.62+progress*.18,.88);
            }
            case SHIELD -> {
                int count=low?3:5;
                for(int i=0;i<count;i++) {
                    double a=i*Math.PI*2/count+phase*.5;
                    var point=at.add(Math.cos(a)*r,.52+Math.sin(a*2)*.13,Math.sin(a)*r);
                    var tangent=new Vec3(-Math.sin(a),.14,Math.cos(a)).normalize();
                    blade(point,tangent,a,.4,.92);
                    if(!low)wake(point.subtract(tangent.scale(.48)),point,.13,.56);
                }
                seal(at.add(0,.055,0),r,.7,false);
            }
            case PILLAR,WALL -> {wake(at,end,.35,.9);slash(at.add(0,.5,0),f,r,.6,.95);}
        }
    }
    private void basicSwing(Vec3 at,Vec3 f){
        var s=side(f);var u=s.cross(f).normalize();
        double t=Math.min(1,progress*1.25);
        if(p.angle()==NightBasicVisuals.STAB){
            Vec3 tip=at.add(f.scale(.2+t*.62));
            wake(at.subtract(f.scale(.2)),tip,.13,.9);
            plane(tip,f,u,.28,.18,NIGHT_GRAY_SLASH,SILVER,.9,0,true);
            if(!low)smoke(at.subtract(f.scale(.1)),.15,phase,.4,2);
        }else if(p.angle()==NightBasicVisuals.HAMMER){
            Vec3 head=at.add(f.scale(.15)).add(u.scale(.55-t*.95));
            // Narrow vertical cut: not a large horizontal crescent covering the crosshair.
            plane(head,u.scale(-1),f,.48,.21,NIGHT_GRAY_SLASH,WHITE,.95,0,true);
            plane(head.add(s.scale(.02)),u.scale(-1),s,.44,.17,NIGHT_GRAY_SLASH,ASH,.67,2,true);
            wake(head.add(u.scale(.45)),head,.13,.7);
        }else{
            Vec3 head=at.add(s.scale(.4-t*.8)).add(f.scale(.25));
            slash(head,f,.42,1.1-t*.45,.92);
            if(!low)wake(at.add(s.scale(.45)),head,.12,.55);
        }
    }
    /** Crisp lingering 3D trajectory ribbon for Shadow Dagger (Q) segments, strictly bounded in [at, end]. */
    private void daggerTrajectory(Vec3 at,Vec3 end,Vec3 f,Vec3 s){
        var u=s.cross(f).normalize();
        double reveal=p.life()<=8?Math.clamp(age,.35,1.0):1.0;
        Vec3 tip=at.lerp(end,reveal);
        Vec3 tail=at.lerp(tip,progress*progress*.72);
        var seg=tip.subtract(tail);
        if(seg.lengthSqr()<1E-8)return;
        double halfLen=seg.length()*.5;
        Vec3 mid=tail.lerp(tip,.5);
        double energy=Math.pow(1-progress,1.25);
        boolean clone=p.angle()==NightVisuals.REGULAR||p.angle()==NightVisuals.ULTIMATE||p.angle()==NightVisuals.REMNANT;
        boolean ult=p.angle()==NightVisuals.ULTIMATE;
        double coreW=(clone?(ult?.14:.11):.16)*(1-.38*progress);
        double sheathW=(clone?(ult?.32:.26):.40)*(1-.32*progress);
        // High-contrast crossed bright trajectory core rail (readable from any viewing angle).
        plane(mid,f,s,halfLen,coreW,NIGHT_GRAY_WAKE,WHITE,.96*energy,0,false);
        plane(mid,f,u,halfLen,coreW*.94,NIGHT_GRAY_WAKE,WHITE,.92*energy,1,false);
        // Wider tapered outer ink sheath.
        plane(mid,f,s,halfLen,sheathW,NIGHT_GRAY_WAKE,SILVER,.72*energy,2,false);
        plane(mid,f,u,halfLen,sheathW*.88,NIGHT_GRAY_WAKE,ASH,.64*energy,4,false);
        if(!low){
            if(clone&&p.angle()!=NightVisuals.REMNANT){
                double spread=.15*(1-.45*progress);
                for(int sign:new int[]{-1,1}){
                    plane(mid.add(s.scale(sign*spread)),f,u,halfLen*.92,.075*(1-.3*progress),
                            NIGHT_GRAY_WAKE,ult?WHITE:SILVER,.72*energy,sign>0?3:5,false);
                }
            }else if(!clone&&progress<.72){
                Vec3 glint=tail.lerp(tip,.74);
                plane(glint,f,s.add(u).normalize(),Math.min(.28,halfLen*.45),.09*(1-progress),
                        NIGHT_GRAY_BLADE,WHITE,.84*energy,0,false);
            }
            smoke(mid,.18+.12*progress,phase,.34*energy,2);
        }
    }
}
