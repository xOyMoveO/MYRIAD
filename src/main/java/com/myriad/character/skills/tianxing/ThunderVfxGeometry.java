package com.myriad.character.skills.tianxing;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.*;
import java.util.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.skills.tianxing.ThunderLayers.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Spatially layered sprites. Only physical projectiles have solid faces. */
public final class ThunderVfxGeometry {
    static final int THEME = 1;
    static final int RESONANCE = 1, BLINK = 2, ARC_SKILL = 3, GUARD = 4, SLASH = 5, STORM = 6, JUDGMENT = 7;
    static final int WARNING = 359;

    public static boolean judgmentAim(AbilityVfxPayload p) {
        return p.theme() == THEME && p.variant() == JUDGMENT && p.kind() == CHARGE;
    }

    private static boolean circuitBeam(AbilityVfxPayload p) {
        return p.kind() == BEAM && (p.variant() == ARC_SKILL || p.variant() == SLASH);
    }

    private final ThunderLayers layers;
    private final List<Quad> out=new ArrayList<>();
    private final AbilityVfxPayload p;
    private final double age,progress,phase,clock;
    private final float fade;
    private final boolean low;
    private ThunderVfxGeometry(AbilityVfxPayload p,float age,boolean low){
        this.p=p;this.age=age;this.low=low;progress=Math.clamp(age/p.life(),0,1);
        clock = Math.floorMod(p.started(), 24000) + age;
        phase = clock * .075;
        fade=(float)Math.min(1,(p.life()-age)/Math.max(1,p.life()*.25));
        layers = new ThunderLayers(out,clock,fade,budget(p,low));
    }
    public static AABB bounds(AbilityVfxPayload p) {
        // The oblique trailing crescent extends 2.68 longitudinally and 1.38 transversely.
        double envelope = usesProjectileModel(p) && p.variant()==SLASH ? 3.1 : 2.5;
        return new AABB(p.from(),p.to()).inflate(Math.max(envelope,p.radius()*1.6+1));
    }
    public static float ownerOpacity(int kind){return kind==SHIELD?.24f:kind==CHARGE?.32f:1;}
    public static boolean usesProjectileModel(AbilityVfxPayload p){return p.theme()==THEME&&p.kind()==FLIGHT&&(p.variant()==ARC_SKILL||p.variant()==SLASH);}
    static final int OVERLOAD = 2;

    public static boolean overload(AbilityVfxPayload p) {
        return p.theme() == THEME && (p.variant() == SLASH || p.variant() == JUDGMENT) && p.kind() == BURST && p.angle() == OVERLOAD;
    }

    public static boolean collapse(AbilityVfxPayload p) {
        return p.theme() == THEME && p.variant() == STORM && p.kind() == SEAL && p.angle() == COLLAPSE;
    }

    /** Overload carries the consumed node center and foot. Live arcs and other wedges survive. */
    public static boolean retires(AbilityVfxPayload flash, AbilityVfxPayload old) {
        if (old.owner() != flash.owner() || old.theme() != THEME || old.started() > flash.started()) return false;
        if (collapse(flash)) {
            return old.variant() == STORM && old.kind() == SEAL && !old.personal()
                    && old.from().distanceToSqr(flash.from()) < .01;
        }
        if (!overload(flash) || old.variant() != ARC_SKILL) return false;
        if (old.kind() == BEAM && old.radius() < .05f)
            return old.from().distanceToSqr(flash.from()) < .0001 || old.to().distanceToSqr(flash.from()) < .0001;
        return (old.kind() == PILLAR || old.kind() == SEAL) && old.from().distanceToSqr(flash.to()) < .01;
    }

    // Circuit BEAM angle stores traversal order. Relay arcs continue the sequence with this offset.
    private static final int RELAY = 100;
    static int hop(int order, boolean relay) {
        return order + (relay ? RELAY : 0);
    }

    private record Hop(int order, boolean relay) {
        static Hop decode(AbilityVfxPayload p) {
            if (!circuitBeam(p) || p.angle() <= 0) return null;
            int signal = (int)p.angle();
            int order = signal >= RELAY ? signal - RELAY : signal;
            // Four outward edges plus at most two wedge returns. Other angles are ordinary beams.
            if (signal != p.angle() || order < 1 || order > ThunderCircuit.MAX_CIRCUIT_NODES - 1 + ThunderCircuit.MAX_WEDGES) return null;
            return new Hop(order, signal >= RELAY);
        }
    }
    public static final int RESONANCE_TRAVEL = 3;
    private static final int WAKE_MARKER=358;
    /** Local decoration of a received authoritative segment; never extrapolate past its clipped end. */
    public static AbilityVfxPayload wakeForFlight(AbilityVfxPayload flight){
        if(!flight.valid()||!usesProjectileModel(flight)||flight.from().distanceToSqr(flight.to())<1E-8)return null;
        return new AbilityVfxPayload(flight.owner(),-1,THEME,flight.variant(),TRAIL,flight.from(),flight.to(),
                flight.radius(),WAKE_MARKER,flight.variant()==SLASH?7:6,flight.started(),flight.personal(),0);
    }
    public static boolean isProjectileWake(AbilityVfxPayload p){
        return p.theme()==THEME&&p.kind()==TRAIL&&(p.variant()==ARC_SKILL||p.variant()==SLASH)&&p.angle()==WAKE_MARKER;
    }
    public static int budget(AbilityVfxPayload p,boolean low){return usesProjectileModel(p)?(low?320:1200):(low?80:192);}
    public static List<Quad> build(AbilityVfxPayload p,float age,boolean reduced){
        if(!p.valid()||age<0||age>=p.life())return List.of();
        var g=new ThunderVfxGeometry(p,age,reduced);g.draw();return List.copyOf(g.out);
    }
    private static Vec3 direction(Vec3 from,Vec3 to){var d=to.subtract(from);return d.lengthSqr()<1E-9?Z:d.normalize();}
    static final int COLLAPSE = 357;
    public static final int STUN = 3, SLOW = 4;

    public static boolean wedge(AbilityVfxPayload p) {
        return p.theme() == THEME && p.variant() == ARC_SKILL && p.kind() == PILLAR && p.angle() == 0
                && p.from().distanceTo(p.to()) <= 2.2;
    }

    /** Replace the previous pulse at this anchor without resetting its phase. */
    public static boolean sameWedge(AbilityVfxPayload fresh, AbilityVfxPayload old) {
        return wedge(fresh) && wedge(old) && fresh.owner() == old.owner()
                && fresh.started() >= old.started() && fresh.from().distanceToSqr(old.from()) < 1e-6;
    }

    private void dash(Vec3 start,Vec3 end,Vec3 across,int tint,float opacity){
        Vec3 a=start.subtract(across),b=end.subtract(across),c=end.add(across),d=start.add(across);
        out.add(new Quad(a,b,c,d,tint,opacity*fade));
        out.add(new Quad(d,c,b,a,tint,opacity*fade));
    }

    private void hint(Vec3 at, Vec3 end, Vec3 f, Vec3 s, Vec3 v) {
        // Keep both detail modes evenly spaced. Two crossed strips remain visible from above and side-on.
        double length=at.distanceTo(end);
        int count=Math.clamp((int)Math.round(length/.47),1,20);
        Vec3 half=f.scale(Math.min(.14,length/count*.29));
        for(int i=0;i<count;i++){
            Vec3 mid=at.lerp(end,(i+.5)/count);
            Vec3 start=mid.subtract(half),finish=mid.add(half);
            if(!low){
                dash(start,finish,s.scale(.033),0x238EFF,.28f);
                dash(start,finish,v.scale(.033),0x238EFF,.28f);
            }
            dash(start,finish,s.scale(.018),0x71E7FF,.62f);
            dash(start,finish,v.scale(.018),0x71E7FF,.62f);
        }
    }

    private static Vec3 radial(double angle) {
        return new Vec3(Math.cos(angle),0,Math.sin(angle));
    }

    private static Vec3 fanDirection(Vec3 forward, double angle) {
        return forward.scale(Math.cos(angle)).add(side(forward).scale(Math.sin(angle)));
    }

    private void star(Vec3 center, double size, int tint, int seed, double alpha) {
        Vec3 across = radial(seed*2.4 + phase);
        layers.sheet(center,across.scale(size),UP.scale(size),THUNDER_PIXEL_CORONA,tint,alpha,seed);
        if (!low) layers.sheet(center,side(across).scale(size*.78),UP.scale(size*.88),
                THUNDER_PIXEL_CORONA,tint,alpha*.79,seed+2);
    }

    private void spray(Vec3 center, double radius, int count) {
        for (int i=0; i<count; i++) {
            double t = Math.clamp((progress - .043*(i%4))*1.12,0,1);
            Vec3 dir = radial(i*2.4+p.started()%11);
            double distance = radius*(.13+t*(.64+.12*(i%3)));
            double lift = radius*t*(1-t)*(1.1+.48*(i%5));
            Vec3 point = center.add(dir.scale(distance)).add(0,lift,0);
            double size = (.085 + .08*radius)*(1-.58*t);
            star(point,size,i%4==0 ? GOLD : i%2==0 ? CYAN : ICE,i,1-.55*t);
            if (!low && i%2==0)
                layers.span(point.subtract(dir.scale(distance*.38)), point, UP.scale(size*.7),
                        THUNDER_PIXEL_SEAL,CYAN,.78*(1-t),i);
        }
    }

    /** Two thin filaments cross at the centerline. The slower, wider wake drifts behind them. */
    private void bolt(Vec3 a, Vec3 b, double half, int seed) {
        if (a.distanceToSqr(b)<1e-9) return;
        Vec3 f=direction(a,b), s=side(f), up=s.cross(f);
        double roll = phase*1.6 + seed;
        Vec3 width = up.scale(Math.cos(roll)).add(s.scale(Math.sin(roll)));
        layers.span(a,b,width.scale(half),THUNDER_PIXEL_BOLT,ICE,1,seed);
        layers.span(a,b,width.cross(f).scale(half*.76),THUNDER_PIXEL_BOLT,CYAN,.89,seed+3);
        if (!low) {
            Vec3 delta = width.cross(f).scale(.095*half);
            layers.span(a.add(delta),b.add(delta),width.scale(half*1.42),THUNDER_PIXEL_SEAL,BLUE,.58,seed+1);
        }
    }

    /** Unwrap a single stroke around the orbit. Back and front portions sort independently. */
    private void orbit(Vec3 center, double r, double angle, double sweep, double tilt, double half,
                       int material, int color, int seed, double alpha) {
        int count = low ? 5 : 10;
        Vec3 previous = null, width = null;
        for (int i=0; i<=count; i++) {
            double t = (double)i/count;
            Vec3 dir = radial(angle + t*sweep);
            double rise = tilt*(2*t-1) + half*.24*Math.sin(8*t+angle);
            Vec3 point = center.add(dir.scale(r)).add(0,rise,0);
            Vec3 edge = UP.add(dir.scale(.36*Math.cos(phase+5*t))).scale(half*(.51+.49*Math.sin(Math.PI*t)));
            if (i>0) layers.strip(previous,point,width,edge,t-1.0/count,t,material,color,alpha,seed);
            previous=point;
            width=edge;
        }
    }

    private void guard(Vec3 feet, double r) {
        // Driven by the shared clock, so the six-tick status refresh never rewinds a sweep.
        double angle = clock*.17, pulse = .5+.5*Math.cos(clock*Math.PI/10);
        double radius = r*(1.18+.22*pulse);
        orbit(feet.add(0,.94,0),radius,angle,5.54,.53,.46,THUNDER_PIXEL_SEAL,ICE,0,1);
        orbit(feet.add(0,1.08,0),radius*1.12,-angle*.81,4.8,-.4,.34,THUNDER_PIXEL_BOLT,CYAN,4,.92);
        orbit(feet.add(0,.86,0),radius*1.04,angle-.46,5.28,.52,.56,THUNDER_PIXEL_SEAL,BLUE,3,.52);
        if (!low) orbit(feet.add(0,.41,0),radius*.91,angle*1.3,3.7,.24,.23,THUNDER_PIXEL_BOLT,ICE,6,.92);
        rim(feet.add(0,.055,0),radius*1.08,.17,-angle*.42,1,CYAN);
        for (int i=0; i<(low?4:10); i++) {
            double t = (clock*.047+i*.31)%1;
            star(feet.add(radial(angle+i*2.4).scale(radius+.08)).add(0,.16+1.78*t,0),
                    .12,i%5==0 ? GOLD : ICE,i,Math.sin(Math.PI*t));
        }
    }

    /** A broken edge lies on the ground. Its brighter front and echoes can expand separately. */
    private void rim(Vec3 at, double radius, double width, double angle, double fill, int color) {
        int count = low ? 10 : 20;
        double step = Math.PI*2/count;
        for (int i=0; i<count; i++) {
            double a = angle+step*i;
            Vec3 u=radial(a), v=radial(a+step*fill);
            // Keep one edge anchored at the true radius, even for low detail and collapsing rings.
            double half = Math.min(width,radius*.31);
            int part = i%5;
            layers.strip(at.add(u.scale(radius-half)),at.add(v.scale(radius-half)),
                    u.scale(-half),v.scale(-half),part/5.0,(part+1)/5.0,
                    fill<1 ? THUNDER_PIXEL_BOLT : THUNDER_PIXEL_SEAL,color,.98,i/5);
        }
    }

    private void pulse(Vec3 at, double r) {
        boolean relay = r < ThunderGuardSkill.PULSE_RADIUS;
        rim(at,r,.148,phase*.16,relay ? .73 : 1,relay ? CYAN : ICE);
        double spread = r*(.24+.76*progress);
        rim(at.add(0,.042,0),spread,.22,-phase*.32,1,relay ? ICE : CYAN);
        if (!low) rim(at.add(0,.024,0),spread*.965,.159,phase*.37,.82,BLUE);
        for (int i=0; i<(low ? 4 : 10); i++) {
            Vec3 dir = radial(i*2.4+phase);
            Vec3 point = at.add(dir.scale(spread));
            layers.span(point,point.add(0,.18+.32*Math.sin(progress*Math.PI),0),
                    side(dir).scale(.18),THUNDER_PIXEL_BOLT,CYAN,.82,i);
        }
    }

    private void stormRim(Vec3 at, double r) {
        boolean warning = p.angle()==WARNING, closing=collapse(p);
        double reach = closing ? r*(1-progress) : r;
        rim(at,reach,warning ? .24 : .22,phase*.16,warning ? .72 : 1,ICE);
        if (warning) {
            rim(at.add(0,.012,0),r*(.2+.74*progress),.21,-phase*.34,.69,BLUE);
        } else if (!closing) {
            rim(at.add(0,.018,0),r*.96,.14,-phase*.26,.8,BLUE);
            for (int i=0; i<(low ? 5 : 12); i++) {
                Vec3 dir=radial(Math.PI*2*i/(low ? 5 : 12));
                double power=.5+.5*Math.sin(clock*.63+i);
                Vec3 foot=at.add(dir.scale(r));
                layers.span(foot,foot.add(dir.scale(.18)).add(0,.18+.44*power,0),side(dir).scale(.2),
                        THUNDER_PIXEL_BOLT,CYAN,.45+.55*power,i);
            }
        } else {
            rim(at.add(0,.024,0),reach*.88,.28,-phase,.86,CYAN);
        }
    }

    private void impact(Vec3 at, Vec3 f, double r) {
        Vec3 s=side(f), v=s.cross(f);
        double scale=r*(.8+.48*Math.sin(progress*Math.PI));
        layers.flash(at,s.scale(scale),v.scale(scale),progress,ICE,1);
        layers.flash(at.add(f.scale(.035)),f.scale(scale*.85),v.scale(scale*.82),progress-.08,CYAN,.91);
        star(at,scale*.54,ICE,1,1-progress);
        spray(at,r,low ? 4 : 10);
    }

    /** The center is the circuit endpoint, 0.9 above the foot. Only the surrounding sparks drift. */
    private void wedgeSpark(Vec3 at) {
        Vec3 core=at.add(0,.85,0);
        double pulse=.5+.5*Math.sin(clock*.39);
        double radius=.21+.045*pulse;
        star(core,.31+.11*pulse,ICE,2,1);
        // A pair of open, counter-facing kites holds the silhouette at grazing angles.
        for (int i=0; i<2; i++) {
            Vec3 axis=radial(clock*.062+i*Math.PI*.5);
            Vec3 tip=core.add(0,.37+.04*pulse,0);
            Vec3 bottom=core.add(0,-.38,0);
            for (int sign : new int[]{-1,1}) {
                Vec3 edge=axis.scale(sign*radius);
                Vec3 corner=core.add(edge).add(0,.04*sign,0);
                Vec3 half=axis.scale(.126);
                layers.span(tip,corner,half,THUNDER_PIXEL_SEAL,i==0 ? ICE : CYAN,1,i+sign);
                layers.span(corner,bottom,half,THUNDER_PIXEL_BOLT,ICE,.97,i+sign+2);
            }
            layers.span(at,core,axis.scale(.15+.05*pulse),THUNDER_PIXEL_BOLT,CYAN,.94,i+1);
        }
        orbit(core,.29,phase*2.2,4.9,.16,.13,THUNDER_PIXEL_SEAL,BLUE,2,.92);
        if (!low) orbit(core,.32,-phase*1.6,3.6,-.18,.098,THUNDER_PIXEL_BOLT,ICE,5,.87);
        for (int i=0; i<(low ? 3 : 7); i++) {
            double t=(clock*.041+i*.33)%1;
            Vec3 point=at.add(radial(phase*2+i*2.4).scale(.46-.28*t)).add(0,.08+t*1.16,0);
            star(point,.085+.056*t,i%3==0 ? GOLD : CYAN,i,Math.sin(Math.PI*t));
        }
    }

    private void strike(Vec3 at, Vec3 end, double r) {
        boolean storm=p.variant()==STORM, main=storm && r>=NineThunderSkill.RADIUS;
        boolean finale=main && p.angle()==1;
        Vec3 axis=direction(at,end), s=side(axis), v=s.cross(axis);
        Vec3 center=at.lerp(end,.5), vertical=end.subtract(at).scale(.5);
        double width=(main ? (finale ? 2.44 : 2.09) : .82)*(1-.67*progress);
        int seed=(int)Math.floorMod(p.started(),7);
        // Main downstroke, transverse fork and the preceding blue exposure dissipate out of phase.
        layers.sheet(center,s.scale(width),vertical,THUNDER_PIXEL_PILLAR,ICE,1,seed);
        layers.sheet(center,v.scale(width*.89),vertical,THUNDER_PIXEL_PILLAR,CYAN,.94,seed+3);
        if (!low) layers.sheet(center.add(s.scale(width*.13)),s.add(v.scale(.37)).scale(width*1.19),
                vertical,THUNDER_PIXEL_PILLAR,BLUE,.68*(1-progress),seed-1);
        if (main) {
            int forks=low ? 3 : 6;
            for (int i=0; i<forks; i++) {
                Vec3 dir=radial(i*Math.PI*2/forks+seed);
                Vec3 base=at.add(dir.scale(r*(.32+.51*progress)));
                bolt(at.lerp(end,.36+.13*(i%4)),base,.83*(1-.65*progress),i);
                layers.span(at,base,side(dir).scale(.71),THUNDER_PIXEL_BOLT,ICE,.94,i);
                layers.flash(base.add(0,.13,0),side(dir).scale(.64),UP.scale(.72),progress-i*.026,ICE,.98);
            }
            rim(at.add(0,.028,0),r*(.15+.83*progress),.26,phase,.85,CYAN);
        } else if (storm && r==NineThunderSkill.WEDGE_RESONANCE_RADIUS) {
            pulse(at,r);
        }
        layers.flash(at.add(0,.05,0),X.scale(main?2.8:.82),Z.scale(main?2.8:.82),progress,ICE,1);
        if (main || !storm || r!=NineThunderSkill.WEDGE_RESONANCE_RADIUS)
            spray(at.add(0,.09,0),main ? 2.5 : .83,low ? 4 : 12);
    }

    private void fan(Vec3 at, Vec3 f, double r, boolean warning) {
        Vec3 forward=direction(Vec3.ZERO,new Vec3(f.x,0,f.z));
        double half=Math.toRadians(Math.clamp(p.angle(),1,180)*.5);
        double reach=warning ? r : r*(.52+.48*Math.min(1,progress*1.65));
        int count=low ? 8 : 16;
        for (int i=0; i<count; i++) {
            Vec3 a=fanDirection(forward,half*(2.0*i/count-1));
            Vec3 b=fanDirection(forward,half*(2.0*(i+1)/count-1));
            Vec3 from=at.add(a.scale(reach)), to=at.add(b.scale(reach));
            if (warning) {
                layers.span(from,from.lerp(to,.87),a.scale(.17),THUNDER_PIXEL_SEAL,CYAN,.95,i+3);
                layers.span(from,to,a.scale(.13),THUNDER_PIXEL_BOLT,ICE,.87,i);
            } else {
                double height=.69+.56*Math.sin(progress*Math.PI);
                int j=i%4;
                layers.strip(from.add(0,.17,0),to.add(0,.17,0),UP.scale(height),UP.scale(height),
                        j*.25,(j+1)*.25,THUNDER_PIXEL_SEAL,BLUE,.89,i/4);
                if (!low) layers.span(from,to,a.scale(.27),THUNDER_PIXEL_BOLT,CYAN,.92,i);
            }
        }
        if (warning) {
            for (int sign:new int[]{-1,1}) {
                Vec3 dir=fanDirection(forward,half*sign);
                layers.span(at,at.add(dir.scale(r)),side(dir).scale(.19),THUNDER_PIXEL_SEAL,CYAN,.94,sign+3);
                layers.span(at,at.add(dir.scale(r)),side(dir).scale(.16),THUNDER_PIXEL_BOLT,ICE,.78,sign);
            }
            return;
        }
        int rays=low ? 3 : 5;
        for (int i=0; i<rays; i++) {
            Vec3 dir=fanDirection(forward,half*(2.0*i/(rays-1)-1));
            Vec3 start=at.add(dir.scale(.26)), end=at.add(dir.scale(r));
            Vec3 mid=at.add(dir.scale(r*.48)).add(0,.14,0).add(side(dir).scale(.16*Math.sin(i+progress*8)));
            bolt(start,mid,.68,i);
            bolt(mid,end,.76,i+1);
            layers.span(start,end,side(dir).scale(.88),THUNDER_PIXEL_SEAL,CYAN,.84,i);
            layers.flash(end.add(0,.22,0),side(dir).scale(.81),UP.scale(.93),progress-i*.027,GOLD,.9);
        }
        spray(at.add(forward.scale(.62)),.91,low ? 2 : 6);
    }

    private void charge(Vec3 at, Vec3 end, Vec3 f, Vec3 s, Vec3 v, double r) {
        if (p.variant()==JUDGMENT) {
            fan(at,f,r,true);
            return;
        }
        for (int sign:new int[]{-1,1}) {
            Vec3 offset=s.scale(sign*r);
            Vec3 a=at.add(offset), b=end.add(offset.scale(p.variant()==SLASH ? .5 : .1));
            layers.span(a,b,s.scale(.093),THUNDER_PIXEL_BOLT,CYAN,.89,0);
            layers.span(a,b,v.scale(.105),THUNDER_PIXEL_BOLT,ICE,.86,2);
            double t=(clock*.14+.5)%1;
            layers.span(a.lerp(b,t*.72),a.lerp(b,t),v.scale(.19),THUNDER_PIXEL_SEAL,ICE,.94,sign);
        }
    }

    private void shield(Vec3 at, Vec3 s, double r) {
        if (p.variant()==ARC_SKILL && p.anchor()>=0 && p.angle()>=1 && p.angle()<=SLOW) {
            int stage=(int)p.angle();
            if (stage==STUN || stage==SLOW) {
                double length=.15+2*Math.min(1,age/2);
                Vec3 center=at.add(0,2.85-length*.5,0);
                layers.sheet(center,s.scale(.61),UP.scale(length*.5),THUNDER_PIXEL_PILLAR,ICE,1,1);
                layers.sheet(center,s.cross(UP).scale(.49),UP.scale(length*.5),THUNDER_PIXEL_PILLAR,CYAN,.9,4);
                if (stage==SLOW) rim(at.add(0,.12,0),.59,.12,phase,1,CYAN);
                else impact(at.add(0,1.33,0),s.cross(UP),.37);
            } else {
                for (int i=0; i<stage; i++) {
                    Vec3 center=at.add(0,.85+i*.39,0);
                    double angle=phase*1.9+i*Math.PI;
                    orbit(center,.49,angle,5.6,.05,.136,THUNDER_PIXEL_BOLT,ICE,2*i,1);
                    orbit(center,.51,angle-.27,4.2,.06,.147,THUNDER_PIXEL_SEAL,BLUE,i,.64);
                    star(center.add(s.scale(.51)),.115,i==0 ? CYAN : GOLD,i,1);
                }
            }
        } else if (p.variant()==RESONANCE) {
            Vec3 center=at.add(s.scale(.48)).add(0,1.3,0);
            orbit(center,.18,phase*3,5,.15,.14,THUNDER_PIXEL_BOLT,CYAN,0,.98);
            star(center,.24,ICE,0,1);
        } else guard(at,r);
    }

    private void beam(Vec3 at, Vec3 end, Vec3 f, Vec3 s, Vec3 v) {
        if (at.distanceToSqr(end)<1e-9) return;
        if (circuitBeam(p) && p.radius()<.05f) {
            hint(at,end,f,s,v);
            return;
        }
        if (p.variant()==BLINK) {
            // Streaks detach from the arrival and disintegrate along the original blink path.
            bolt(at,end,.48*(1-.65*progress),1);
            int count=low ? 6 : 14;
            for (int i=0; i<count; i++) {
                double t=(i+.5)/count;
                Vec3 drift=s.scale(Math.sin(i*2.4)*(.16+progress*.31)).add(v.scale(.34*Math.cos(i*2.1)));
                Vec3 start=at.lerp(end,t*.7).add(drift);
                Vec3 dest=at.lerp(end,t).add(drift.scale(.81));
                layers.span(start,dest,v.scale(.13),THUNDER_PIXEL_SEAL,i%2==0 ? ICE : BLUE,.95,i);
                star(dest,.1,CYAN,i,.8);
            }
            return;
        }
        Hop hop=Hop.decode(p);
        boolean splash=p.variant()==RESONANCE && p.kind()==BEAM && p.angle()==RESONANCE_TRAVEL;
        double delay=hop!=null ? (hop.order()-1)*.6 : splash ? RESONANCE_TRAVEL : 0;
        double elapsed=age-delay;
        if (elapsed<0) return;
        boolean moving=hop!=null || splash;
        Vec3 head=moving ? at.lerp(end,Math.min(1,(elapsed+.08)/1.6)) : end;
        boolean relay=hop!=null && hop.relay();
        double width=relay ? .44 : .61;
        double distance=at.distanceTo(head);
        int parts=Math.clamp((int)Math.ceil(distance/2.2),1,low ? 3 : 5);
        Vec3 last=at;
        for (int i=1; i<=parts; i++) {
            Vec3 next=at.lerp(head,(double)i/parts);
            if (i<parts) next=next.add(s.scale(.17*Math.sin(i*2.4+Math.floor(clock*.5))))
                    .add(v.scale(.15*Math.cos(i*4.5+phase)));
            bolt(last,next,Math.min(distance*.39,width),i);
            if (i<parts) {
                Vec3 tip=next.add(s.scale(i%2==0 ? .42 : -.42)).add(v.scale(.28)).add(f.scale(.3));
                layers.span(next,tip,v.scale(.18),THUNDER_PIXEL_BOLT,CYAN,.89,i+3);
                star(tip,.087,ICE,i,.8);
            }
            last=next;
        }
        star(head,.21,relay ? GOLD : ICE,0,1);
        if (!moving || elapsed>=1.52)
            layers.flash(head,s.scale(.31),v.scale(.31),moving ? (elapsed-1.52)/4 : progress,ICE,1);
    }

    /** Two crossed traces and separated curling filaments, all transverse to the received path.
     * Even an extremely short final segment ends at its wall-contact plane. */
    private void flightWake(Vec3 from, Vec3 to, Vec3 s, Vec3 v, boolean sword) {
        double energy=Math.pow(1-progress,1.15), shrink=.48+.52*energy;
        int segments=low ? 2 : 5;
        for (int i=0; i<segments; i++) {
            double t=(double)i/segments, u=(double)(i+1)/segments;
            Vec3 a=from.lerp(to,t), b=from.lerp(to,u);
            double width=(sword ? .28 : .19)*shrink;
            layers.strip(a,b,s.scale(width*(.5+t)),s.scale(width*(.5+u)),t,u,THUNDER_PIXEL_BOLT,ICE,.96*energy,0);
            layers.strip(a,b,v.scale(width),v.scale(width),t,u,THUNDER_PIXEL_BOLT,BLUE,.8*energy,2);
            for (int sign:new int[]{-1,1}) {
                double height=sign*(sword ? .58 : .29)*shrink;
                Vec3 left=a.add(v.scale(height*(.5+.5*t))).add(s.scale(.09*Math.sin(phase+5*t)));
                Vec3 right=b.add(v.scale(height*(.5+.5*u))).add(s.scale(.09*Math.sin(phase+5*u)));
                layers.strip(left,right,v.scale(width*.55),v.scale(width*.74),t,u,THUNDER_PIXEL_BOLT,CYAN,.84*energy,sign+4);
            }
        }
    }

    private void flight(Vec3 at, Vec3 end, Vec3 f, Vec3 s, Vec3 v, boolean sword) {
        if (at.distanceToSqr(end)<1e-9) return;
        Vec3 head=at.lerp(end,Math.min(1,age));
        if (age<1 && usesProjectileModel(p)) ThunderProjectileModels.append(out,head,f,sword,low,fade);
        bolt(at.subtract(f.scale(.6)),head,sword ? .23 : .17,0);
        if (age>=1) return;
        if (sword) {
            int count=low ? 2 : 3;
            for (int i=0; i<count; i++) {
                Vec3 center=head.subtract(f.scale(.91+i*.28));
                Vec3 axis=v.add(s.scale((i-1)*.24)).normalize();
                layers.sheet(center,f.scale(1.45-i*.12),axis.scale(1.58-i*.1),THUNDER_PIXEL_SLASH,
                        i==0 ? ICE : i==1 ? CYAN : BLUE,1-.24*i,-i*2);
            }
        } else {
            star(head.subtract(f.scale(.24)),.39,ICE,1,1);
        }
        for (int sign:new int[]{-1,1}) {
            Vec3 tip=head.subtract(f.scale(sword ? .46 : .34)).add(v.scale(sign*(sword ? .72 : .21)));
            Vec3 tail=tip.subtract(f.scale(sword ? 1.05 : .8)).add(s.scale(sign*.13));
            bolt(tail,tip,.22,sign+2);
            if (!low) bolt(tip,head.subtract(f.scale(.1)),.15,sign+3);
        }
    }

    static int resonanceTravel(Vec3 origin, Vec3 target) {
        return origin.distanceToSqr(target)<1e-8 ? 0 : RESONANCE_TRAVEL;
    }

    /** Recorded single-target hit. A narrow crescent stays on the hit line in any view. */
    private void resonance(Vec3 at, Vec3 end, Vec3 f, Vec3 side, Vec3 up) {
        double distance=at.distanceTo(end);
        double travel=resonanceTravel(at,end);
        if (age>=travel) {
            double t=(age-travel)/(p.life()-travel);
            layers.flash(end,side.scale(.36),up.scale(.69),t,ICE,1);
            layers.flash(end,f.scale(.34),up.scale(.6),t,CYAN,.85);
            star(end,.24,ICE,1,1-t);
            return;
        }
        // A slight yaw keeps the edge readable along the caster's line of sight.
        double t=age/travel;
        double reach=Math.min(.68,distance*.4);
        double front=reach+(distance-reach)*t;
        Vec3 head=at.add(f.scale(front));
        double height=.76+.26*Math.sin(t*Math.PI);
        for (int i=0; i<(low ? 2 : 3); i++) {
            double lag=Math.min(front*.35,i*.19);
            double half=Math.min((front-lag)*.5,reach*(.76-.1*i));
            Vec3 center=head.subtract(f.scale(lag+half));
            Vec3 right=f.scale(half).add(side.scale(i==1 ? -.18 : .22));
            Vec3 vertical=up.scale(height*(1-.1*i)).add(side.scale(.055));
            layers.sheet(center,right,vertical,THUNDER_PIXEL_SLASH,
                    i==0 ? ICE : i==1 ? CYAN : BLUE,1-.28*i,-2*i);
        }
        for (int sign : new int[]{-1,1}) {
            Vec3 wing=head.add(up.scale(sign*height*.41)).subtract(f.scale(front*.2));
            Vec3 tail=wing.subtract(f.scale(Math.min(front*.72,1.1))).add(side.scale(sign*.09));
            layers.span(tail,wing,up.scale(.18),THUNDER_PIXEL_BOLT,CYAN,.86,sign+1);
            if (!low) layers.span(tail,wing,side.scale(.14),THUNDER_PIXEL_SEAL,BLUE,.64,sign+3);
        }
    }

    private void arc(Vec3 at, Vec3 f, double r) {
        if (p.variant()==JUDGMENT) {
            fan(at,f,r,false);
            return;
        }
        double half=Math.toRadians(p.angle()*.5);
        double reach=r*(.27+.73*Math.min(1,progress*2.5));
        int steps=low ? 7 : 14;
        for (int i=0; i<steps; i++) {
            double t=(double)i/steps, u=(double)(i+1)/steps;
            Vec3 a=fanDirection(f,half*(2*t-1)), b=fanDirection(f,half*(2*u-1));
            Vec3 start=at.add(a.scale(reach)).add(0,t*.48,0), end=at.add(b.scale(reach)).add(0,u*.48,0);
            layers.strip(start,end,UP.scale(.38),UP.scale(.38),t,u,THUNDER_PIXEL_BOLT,ICE,1,0);
            layers.strip(start,end,a.scale(.61),b.scale(.61),t,u,THUNDER_PIXEL_SEAL,CYAN,.96,2);
            if (!low) layers.strip(start.subtract(a.scale(.27)),end.subtract(b.scale(.27)),
                    UP.scale(.53),UP.scale(.53),t,u,THUNDER_PIXEL_SEAL,BLUE,.7,5);
            if (i%3==1) star(start,.14,ICE,i,.9);
        }
    }

    private void burst(Vec3 at, Vec3 end, Vec3 f, double r) {
        if (overload(p) && p.variant()==JUDGMENT) {
            pulse(end.add(0,.065,0),r);
            impact(at,Z,1.18);
        } else if (p.variant()==BLINK && r>1) {
            rim(at,r,.23,phase,.86,CYAN);
            int rays=low ? 5 : 9;
            for (int i=0; i<rays; i++) {
                Vec3 dir=radial(i*2.4);
                Vec3 tip=at.add(dir.scale(r*(.42+.57*progress)));
                layers.span(at,tip,side(dir).scale(.37),THUNDER_PIXEL_BOLT,ICE,.96,i);
                layers.span(at,tip.add(0,.82*(1-progress),0),UP.scale(.32),THUNDER_PIXEL_SEAL,CYAN,.88,i);
            }
            spray(at,1.9,low ? 4 : 11);
        } else {
            impact(at,f,Math.min(1.45,r));
            if (p.variant()==0) {
                for (int i=0; i<3; i++)
                    orbit(at.add(0,i*.26,0),.45,phase*2+i*2.1,4.7,.08,.19,THUNDER_PIXEL_BOLT,ICE,i,1);
            }
        }
    }

    /** Retain an exact, stationary boundary underneath the circulating selection highlights. */
    private void reticle(Vec3 at, double r) {
        int steps=low ? 16 : 28;
        for (int i=0; i<steps; i++) {
            Vec3 a=radial(2*Math.PI*i/steps), b=radial(2*Math.PI*(i+1)/steps);
            dash(at.add(a.scale(r)),at.add(b.scale(r)),a.add(b).normalize().scale(.014),CYAN,.8f);
        }
        rim(at.add(0,.007,0),r,.14,phase*.56,.85,ICE);
        for (int i=0; i<4; i++) {
            Vec3 dir=radial(i*Math.PI*.5);
            dash(at.add(dir.scale(.12)),at.add(dir.scale(.4)),side(dir).scale(.022),ICE,.97f);
            Vec3 center=at.add(radial(phase+i*Math.PI*.5).scale(r));
            layers.sheet(center,X.scale(.22),Z.scale(.22),THUNDER_PIXEL_CORONA,CYAN,.89,i);
        }
    }

    private void draw() {
        Vec3 at=p.from(), end=p.to(), f=direction(at,end), s=side(f), v=s.cross(f);
        double r=Math.max(.08,p.radius());
        if (isProjectileWake(p)) {
            flightWake(at,end,s,v,p.variant()==SLASH);
            return;
        }
        switch (p.kind()) {
            case RETICLE -> reticle(at,r);
            case FLIGHT -> flight(at,end,f,s,v,p.variant()==SLASH);
            case BEAM, TRAIL -> beam(at,end,f,s,v);
            case ARC -> {
                if (p.variant()==RESONANCE) resonance(at,end,f,s,v);
                else arc(at,f,r);
            }
            case CHARGE -> charge(at,end,f,s,v,r);
            case BURST -> burst(at,end,f,r);
            case SHIELD -> shield(at,s,r);
            case PILLAR -> {
                if (wedge(p)) wedgeSpark(at);
                else strike(at,end,r);
            }
            case SEAL -> {
                if (p.variant()==GUARD && !p.personal()) pulse(at,r);
                else if (p.variant()==STORM && !p.personal()) stormRim(at,r);
                else {
                    rim(at,r,.105,phase*.62,.64,CYAN);
                    for (int i=0; i<4; i++) {
                        Vec3 base=at.add(radial(phase*.62+i*Math.PI/2).scale(r));
                        layers.span(base,base.add(0,.22+.06*Math.sin(clock*.38+i),0),
                                radial(i+phase).scale(.12),THUNDER_PIXEL_BOLT,ICE,.92,i);
                    }
                }
            }
            case WALL -> {
                bolt(at,end,.32,1);
                impact(at,f,.45);
            }
        }
    }
}
