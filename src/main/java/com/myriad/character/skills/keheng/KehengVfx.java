package com.myriad.character.skills.keheng;

import com.myriad.character.ability.*;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.*;
import java.util.*;
import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Chronometric textured layers in world space, separate from the finite physical needle body. */
public final class KehengVfx {
    static final int REWIND_PREVIEW = 91, REWIND_STRIKE = 92;
    public static final int THEME=11,TEAL=0x42D9BD,GOLD=0xF1C76B,WHITE=0xF2F6EA,ECHO=0x8C7CA6;
    public static final int WARNING=300,NATURAL_END=200,INTERRUPTED_END=201,SHIELD_BREAK=202,SHIELD_EXPIRE=203,BASIC=210,
            HOVER_RING=211,GRAZE_FLASH=212,SHATTER_BURST=213,CALIBRATE_BEAM=214,NEEDLE_TIP=215,SHATTER_SPLASH=216;
    // One BURST per contact carries both the blade and its impact. Six consecutive stages per sequence.
    public static final int CUT=220,ECHO_CUT=226,RIFT_HIT=232,RIFT_ECHO=233,PEEL_HIT=234;
    private static final double[] CUT_ANGLES={-42,218,9,114,164,-78};
    // Packet classification and wake checks are shared across heroes. Only geometry needs the mesh.
    private static final class Mesh {
        static final RosterProjectileModels MODELS = RosterProjectileModels.load("keheng_projectiles_mesh.json");
    }
    private KehengVfx(){}
    public static boolean rewindRibbon(AbilityVfxPayload p) {
        return p.theme() == THEME && p.variant() == 6 && p.kind() == TRAIL
                && (p.personal() ? p.angle() == REWIND_PREVIEW : p.angle() == REWIND_STRIKE);
    }
    public static boolean phantom(AbilityVfxPayload p) {
        return p.theme() == THEME && p.variant() == 4 && p.kind() == TRAIL
                && p.angle() >= CUT && p.angle() < RIFT_HIT;
    }
    public static boolean persistent(AbilityVfxPayload p){return p.theme()==THEME&&p.instance()>0&&(p.kind()==SEAL||p.kind()==CHARGE);}
    public static boolean replaces(AbilityVfxPayload incoming,AbilityVfxPayload old){
        if(incoming.theme()!=THEME||old.theme()!=THEME||incoming.owner()!=old.owner()||incoming.variant()!=old.variant())return false;
        if (phantom(incoming) && phantom(old))
            return (incoming.angle() >= ECHO_CUT) == (old.angle() >= ECHO_CUT);
        // All segments of one curve share a timestamp. Retire the old preview as a unit.
        if (rewindRibbon(incoming) && rewindRibbon(old) && old.angle() == REWIND_PREVIEW)
            return incoming.angle() == REWIND_STRIKE || incoming.started() != old.started();
        if(incoming.kind()==BURST&&(incoming.angle()==SHIELD_BREAK||incoming.angle()==SHIELD_EXPIRE))return old.kind()==SHIELD&&old.anchor()==incoming.anchor();
        return incoming.kind()==old.kind()&&incoming.anchor()==old.anchor()&&incoming.instance()==old.instance()
                &&(persistent(incoming)||incoming.kind()==SHIELD||incoming.kind()==SEAL&&incoming.variant()==0);
    }
    public static boolean obsolete(AbilityVfxPayload incoming,AbilityVfxPayload old){return incoming.started()<old.started() && replaces(incoming,old);}
    public static AbilityVfxPayload wakeForFlight(AbilityVfxPayload p){
        return p.theme()==THEME&&p.kind()==FLIGHT&&p.from().distanceToSqr(p.to())>1E-8
                ?new AbilityVfxPayload(p.owner(),-1,THEME,p.variant(),TRAIL,p.from(),p.to(),.12f,0,4,p.started(),false):null;
    }
    public static boolean usesProjectileModel(AbilityVfxPayload p){return p.theme()==THEME&&(p.kind()==FLIGHT||p.kind()==BEAM&&p.angle()!=BASIC||p.kind()==CHARGE&&p.angle()==NEEDLE_TIP);}
    public static int modelFaces(boolean low){return Mesh.MODELS.faces(low?"needle_lod":"needle");}
    public static int modelParts(boolean low){return Mesh.MODELS.parts(low?"needle_lod":"needle");}
    /** Fade the echo at its own eyes and soften close impacts without suppressing warnings. */
    public static float cameraOpacity(AbilityVfxPayload p, Vec3 eye) {
        if (phantom(p)) return (float) Math.clamp(eye.distanceTo(p.to()) / 2, .27, 1);
        if(p.theme()==THEME && p.kind()==BURST && p.angle()>=CUT && p.angle()<=PEEL_HIT)
            return (float)Math.clamp((eye.distanceTo(p.from())-.35)/1.05,.16,1);
        if (p.theme() != THEME || p.kind() != TRAIL || p.angle() < 85 || p.angle() > 90) return 1;
        var offset = eye.subtract(p.from());
        double height = Math.clamp(offset.y, 0, 2);
        double distance = offset.subtract(0, height, 0).length();
        return (float) Math.clamp((distance - .55) / .65, 0, 1);
    }

    public static AABB bounds(AbilityVfxPayload p){
        double extent=p.kind()==FLIGHT?1.02*RosterVfxTuning.PROJECTILE_SCALE:p.radius()+.6;
        if (phantom(p)) extent = 4.6;
        if (p.kind() == TRAIL && p.angle() == 84) extent = 2.8;
        if(p.kind()==BURST&&p.angle()>=CUT&&p.angle()<=PEEL_HIT)extent=1.9;
        // Frustum bounds include the full rotating sprite canvas, including its transparent corners.
        // Visible field alpha has its own exact-radius contract and is not enlarged here.
        if(p.kind()==SEAL)extent=Math.max(extent,p.radius()*1.45);
        if(p.kind()==ARC)extent=Math.max(extent,p.radius()*.94*Math.sqrt(2)+.05);
        if(p.kind()==BURST&&(p.angle()==NATURAL_END||p.angle()==INTERRUPTED_END))
            extent=Math.max(extent,p.radius()*(p.angle()==INTERRUPTED_END?1.08:1)*Math.sqrt(2)+.05);
        return new AABB(p.from(),p.to()).inflate(extent).expandTowards(0,p.variant()==7?3:p.variant()==0?1.3:0,0);
    }
    private static double clock(AbilityVfxPayload p,float age){return (double)p.started()+age;}
    private static void stamp(AbilityMeshBuilder g,Vec3 at,Vec3 right,Vec3 up,double w,double h,int material,double alpha){g.plane(at,right,up,w,h,material,0xFFFFFF,alpha);}
    private static void flat(AbilityMeshBuilder g,Vec3 at,double size,double turn,int material,double alpha){
        var right=new Vec3(Math.cos(turn),0,Math.sin(turn));var across=new Vec3(-Math.sin(turn),0,Math.cos(turn));
        stamp(g,at,right,across,size,size,material,alpha);
    }
    private static void strip(AbilityMeshBuilder g,Vec3 from,Vec3 to,Vec3 normal,double width,int material,double alpha){
        var d=to.subtract(from);if(d.lengthSqr()<1E-10)return;var s=d.cross(normal);if(s.lengthSqr()<1E-10)s=side(d.normalize());s=s.normalize().scale(width*.5);
        if(material==KEHENG_HD_VEIL)g.quad(from.subtract(s),from.add(s),to.add(s),to.subtract(s),0xFFFFFF,alpha,material);
        else g.quad(from.subtract(s),to.subtract(s),to.add(s),from.add(s),0xFFFFFF,alpha,material);
    }
    /** A non-colliding silhouette driven by the recorded spell, independent of the caster's new facing. */
    private static void afterimage(AbilityMeshBuilder g,AbilityVfxPayload p,Vec3 feet,Vec3 forward,Vec3 side){
        boolean echo=p.angle()==85;
        boolean transition=p.angle()>=88;
        double progress=transition?(p.angle()==89?1-g.progress:g.progress):echo?g.progress:0;
        double dissolve=transition?progress:echo?Math.max(0,(progress-.78)/.22):0;
        double opacity=(echo?.53:p.angle()==87?.7:.35)*(1-dissolve);
        int tint=p.angle()==90?0xA497BE:echo?0x72CFC4:GOLD;
        if(transition){
            var watch=feet.add(side.scale(-.45)).add(0,1.08-progress*progress,0);
            stamp(g,watch,side,UP,.28,.28,KEHENG_HD_RING,1-dissolve);
            strip(g,watch,watch.add(0,.27,0),forward,.045,KEHENG_HD_STREAM,opacity);
            if(!g.reduced)for(int i=0;i<16;i++){
                double a=i*Math.PI/8;
                var shard=watch.add(side.scale(Math.cos(a)*(.22+dissolve)))
                        .add(0,Math.sin(a)*(.22+dissolve),0);
                stamp(g,shard,side,UP,.06,.12,KEHENG_HD_SPARK,Math.sin(progress*Math.PI));
            }
        }
        double stroke=switch(p.variant()){
            case 2 -> Math.sin(Math.PI*(progress-.45));
            case 4 -> Math.sin(2*Math.PI*Math.min(2.5,g.age/4))-.7*Math.max(0,(g.age-11)/5);
            case 5 -> Math.sin(3*Math.PI*progress);
            default -> 0;
        };
        var hip=feet.add(0,.77,0);
        var neck=feet.add(0,1.43,0).add(forward.scale(.05));
        g.rod(hip,neck,.207,tint,tint,TEAL,opacity);
        g.rod(neck.add(0,.04,0),neck.add(0,.47+.14*dissolve,0),.22,WHITE,tint,tint,opacity);
        for(int sign:new int[]{-1,1}){
            var foot=feet.add(side.scale(sign*.17)).add(forward.scale(sign*.16));
            g.rod(foot,hip.add(side.scale(sign*.11)),.102,tint,tint,TEAL,opacity);
            var shoulder=neck.add(side.scale(.29*sign)).add(0,-.09,0);
            var hand=shoulder.add(forward.scale(sign==1?.53:.24)).add(side.scale(sign==1?.23*stroke:-.1))
                    .add(0,sign==1?-.12-.18*stroke:-.49,0);
            g.rod(shoulder,hand,.11,tint,tint,TEAL,opacity);
            if(sign==1){
                var axis=forward.scale(.91).add(side.scale(stroke)).add(0,.28-.35*stroke,0).normalize();
                g.rod(hand,hand.add(axis.scale(1.37)),.026,WHITE,tint,GOLD,opacity+.1);
                stamp(g,hand,side,UP,.19,.19,KEHENG_HD_RING,opacity);
            }
        }
        stamp(g,neck.add(0,-.25,0),side,UP,.56,.56,KEHENG_HD_ARC,opacity*.82);
        if(!g.reduced)for(int i=0;i<8;i++){
            double a=i*2.4+progress;
            var shard=circle(feet,.38+.45*dissolve,a,.18+i*.2+.27*dissolve);
            stamp(g,shard,side,UP,.055,.1,KEHENG_HD_SPARK,opacity);
        }
    }

    private static void motes(AbilityMeshBuilder g,Vec3 at,Vec3 right,Vec3 up,double size,double age,double alpha){
        stamp(g,at.add(right.scale(Math.sin(age*.2)*size*.1)),right,up,size,size,KEHENG_HD_MOTES,alpha);
    }
    /** Four explicit boundary nodes remain readable before any connecting arc appears. */
    private static void boundary(AbilityMeshBuilder g,Vec3 at,double r,boolean warning,double connect){
        if(connect>0)flat(g,at,r/.984,0,KEHENG_HD_RING,(warning?.92:.83)*connect);
        for(int i=0;i<4;i++){
            double angle=i*Math.PI/2;var node=circle(at,r-.065,angle,.035);var tangent=new Vec3(-Math.sin(angle),0,Math.cos(angle));
            stamp(g,node.add(0,warning?.18:.09,0),tangent,UP,warning?.24:.09,warning?.36:.15,KEHENG_HD_SPARK,warning?.98:.62);
            if(warning)g.line(node,node.add(0,.38,0),tangent,.055,GOLD,.96);
            if(!g.reduced)flat(g,node,warning?.18:.105,angle,KEHENG_HD_SPARK,.88);
        }
    }
    private static void slicedArc(AbilityMeshBuilder g,Vec3 at,Vec3 right,Vec3 up,double r,double begin,double span,double width,double alpha){
        // One continuous engraving per arc. Adjacent faces share the same radial cut and UV.
        int n=Math.max(g.reduced?4:8,(int)Math.ceil(span*(g.reduced?3:5)));
        for(int i=0;i<n;i++){
            float u0=(float)i/n,u1=(float)(i+1)/n;
            double a=begin+span*u0,b=begin+span*u1;
            var v0=right.scale(Math.cos(a)).add(up.scale(Math.sin(a)));
            var v1=right.scale(Math.cos(b)).add(up.scale(Math.sin(b)));
            var inner0=at.add(v0.scale(r-width*.5));
            var inner1=at.add(v1.scale(r-width*.5));
            var outer1=at.add(v1.scale(r+width*.5));
            var outer0=at.add(v0.scale(r+width*.5));
            g.modelFace(inner0,inner1,outer1,outer0,KEHENG_HD_STREAM,0xFFFFFF,alpha*g.fade,u0,u1,0,1,false);
            g.modelFace(outer0,outer1,inner1,inner0,KEHENG_HD_STREAM,0xFFFFFF,alpha*g.fade,u0,u1,0,1,true);
        }
    }
    /** Two ribbons share the fixed ground axis. Their tips cross as the rift opens. */
    private static Vec3 riftPoint(Vec3 start, Vec3 end, Vec3 side, double u, double phase, int sign) {
        double bow = Math.sin(Math.PI * u);
        double twist = (2 * u - phase) * Math.PI;
        return start.lerp(end, u).add(side.scale(.32 * sign * bow * Math.sin(twist)))
                .add(0, .08 + bow * (.94 + phase * .55 + sign * .51 * Math.cos(twist)), 0);
    }

    private static void rift(AbilityMeshBuilder g, Vec3 start, Vec3 end, Vec3 side, double r, boolean active) {
        double t = g.progress;
        double lift = 1 - Math.pow(1 - t, 3);
        strip(g, start, end, UP, 2 * r, KEHENG_HD_VEIL, active ? .87 * (1 - t) : .14 + .25 * t);
        if (active) strip(g, start, end, UP, .68, KEHENG_HD_STREAM, .96);
        for (int sign : new int[]{-1, 1}) {
            var offset = side.scale((r - .0225) * sign);
            g.line(start.add(offset), end.add(offset), UP, .045, GOLD, .92);
            if (!active) {
                if (g.reduced) continue;
                double u = .5 + sign * .47 * (1 - t * t);
                var marker = start.lerp(end, u).add(0, .065 + .23 * Math.sin(t * Math.PI), 0);
                flat(g, marker, .17, sign * t * 3, KEHENG_HD_SPARK, .94);
                stamp(g, marker, side, UP, .12, .26, KEHENG_HD_SPARK, .86);
                var tail = start.lerp(end, .5 + sign * .48 * (1 - t * t * .6)).add(0, .04, 0);
                strip(g, tail, marker, side, .18, KEHENG_HD_STREAM, .85);
                continue;
            }
            int steps = g.reduced ? 10 : 18;
            int tint = sign > 0 ? WHITE : 0xFFDB93;
            double alpha = (sign > 0 ? .97 : .78) * (1 - t * t) * g.fade;
            Vec3 inner = null, outer = null;
            for (int i = 0; i <= steps; i++) {
                float u = (float) i / steps;
                var center = riftPoint(start, end, side, u, lift, sign);
                double width = .045 + (sign > 0 ? .58 : .33) * Math.sin(Math.PI * u);
                var across = UP.add(side.scale(sign * .39)).scale(width);
                var nextInner = center.subtract(across);
                var nextOuter = center.add(across);
                if (i > 0) {
                    float prev = (float) (i - 1) / steps;
                    g.modelFace(inner, nextInner, nextOuter, outer, KEHENG_HD_STREAM, tint, alpha, prev, u, 0, 1, false);
                    g.modelFace(outer, nextOuter, nextInner, inner, KEHENG_HD_STREAM, tint, alpha, prev, u, 0, 1, true);
                    // Extrude vertically so the highlight cannot run past either tip.
                    if (!g.reduced) {
                        double edge = .012 + .054 * Math.sin(Math.PI * (prev + u) * .5);
                        g.quad(inner, nextInner, nextInner.add(0,edge,0), inner.add(0,edge,0),
                                sign > 0 ? TEAL : GOLD, .86 * (1 - t * t), 0);
                    }
                }
                inner = nextInner;
                outer = nextOuter;
            }
            if (!g.reduced) {
                var spark = riftPoint(start, end, side, .5 + sign * .46 * lift, lift, sign);
                var axis = direction(start, end);
                stamp(g, spark, side, UP, .23, .41, KEHENG_HD_SPARK, 1 - t);
                stamp(g, spark, axis, UP, .28, .36, KEHENG_HD_SPARK, 1 - t);
                // Short gilded ticks peel away behind the two moving tips.
                for (int j = 1; j <= 6; j++) {
                    double u = .5 + sign * (.46 * lift - .055 * j);
                    var tick = riftPoint(start, end, side, u, lift, sign).add(0, .07 * j * t, 0);
                    double size = .22 - .022 * j;
                    g.plane(tick, axis, UP.add(axis.scale(.48 * sign)), size * .32, size,
                            KEHENG_HD_SPARK, GOLD, (1 - t) * .88);
                }
            }
        }
    }

    private static void escapement(AbilityMeshBuilder g,Vec3 at,double r,double elapsed,double deploy){
        // Hold each tooth, then snap forward over the last tick of the beat.
        double beat=elapsed/5, fraction=beat-Math.floor(beat);
        double step=Math.clamp((fraction-.8)*5,0,1);
        double turn=(Math.floor(beat)+step*step*(3-2*step))*Math.PI/6;
        var pivot=at.add(0,.065,0);
        var tip=circle(pivot,r*.78*deploy,turn,0);
        strip(g,circle(pivot,r*.13*deploy,turn,0),tip,UP,.63,KEHENG_HD_STREAM,.98);
        flat(g,tip,.16,turn,KEHENG_HD_SPARK,.97);
        if(!g.reduced){
            slicedArc(g,pivot,X,Z,r*.66,turn-1.45,1.45,.42,.82*deploy);
            flat(g,at.add(0,.028,0),r*.79,-elapsed*.027,KEHENG_HD_ARC,.66*deploy);
        }
    }
    /** The contact normal comes from the actual attack, including echoes from a prior position.
     * The blade crosses the incoming face, the curved wake turns away around the body.
     * Only the sixth confirmed hit opens the watch dial. */
    private static void strike(AbilityMeshBuilder g,AbilityVfxPayload p,Vec3 at,Vec3 d,Vec3 s,Vec3 up){
        int stage=(int)p.angle();
        boolean rift=stage==RIFT_HIT||stage==RIFT_ECHO;
        boolean echo=stage>=ECHO_CUT&&stage<RIFT_HIT||stage==RIFT_ECHO;
        int stroke=rift?0:stage-(echo?ECHO_CUT:CUT);
        boolean last=stroke==5;
        double angle=Math.toRadians(rift?90:CUT_ANGLES[stroke]);
        var blade=s.scale(Math.cos(angle)*(echo?-1:1)).add(up.scale(Math.sin(angle)));
        var across=blade.cross(d).normalize();
        double t=g.progress,open=1-Math.pow(1-Math.min(1,g.age/2),3);
        double reach=(rift?.78:last?1.38:1.04)*(.73+.27*open);
        double power=echo?.37:.96;
        double tail=Math.max(0,(t-.35)/.65);
        var root=at.subtract(blade.scale(reach*(1-1.25*tail)));
        var tip=at.add(blade.scale(reach));
        int tint=echo?0xACA1FF:0xFFFFFF;
        g.plane(root.lerp(tip,.5),blade,across,root.distanceTo(tip)*.5,(last?.53:.36)*(1-.6*t),
                KEHENG_HD_STREAM,tint,power*(1-t*t));
        double flash=(last?.57:.36)*(.65+.35*open);
        g.plane(at.subtract(d.scale(.035)),blade,across,flash,flash,KEHENG_HD_IMPACT,tint,
                power*Math.max(0,1-g.age/(last?4:2.6)));
        g.plane(at.subtract(d.scale(.11)),d,up,flash*1.24,flash*.82,KEHENG_HD_SPARK,tint,
                power*Math.max(0,1-g.age/3));
        // Crossing the depth axis keeps the strike visible to side observers, also in low detail.
        var tilt=across.scale(.46).add(d.scale(.888));
        double sweep=last?2.28:1.86;
        slicedArc(g,at.add(tilt.scale(.56)),blade,tilt,.73,-Math.PI/2-sweep*.5+(g.reduced?0:t*.55),
                sweep,last?.48:.34,power*(1-t));
        if(last){
            var dial=at.subtract(d.scale(.08));
            double turn=g.reduced?0:open*.5+t*.35;
            var hand=s.scale(Math.cos(turn)).add(up.scale(Math.sin(turn)));
            double size=g.reduced?.77:.49+.41*open;
            g.plane(dial,hand,hand.cross(d),size,size,KEHENG_HD_RING,tint,power*(1-t));
        }
        if(g.reduced)return;
        double travel=Math.min(1,g.age/2.3);
        var glint=at.lerp(tip,travel).subtract(d.scale(.055));
        stamp(g,glint,across,blade,.13,.25,KEHENG_HD_SPARK,power*(1-t));
        if(g.age>.5){
            var back=at.add(d.scale(.1)).add(across.scale(.09));
            g.plane(back,blade,d,reach*.87,.38,KEHENG_HD_VEIL,tint,power*.5*(1-t));
            motes(g,at.subtract(d.scale(.14)),blade,across,(last?1.13:.83)*(.46+.54*open),
                    g.age,power*.67*(1-t));
        }
    }
    private static void contact(AbilityMeshBuilder g,AbilityVfxPayload p,Vec3 at,Vec3 d,Vec3 s,Vec3 up){
        double t=g.progress,small=p.angle()==BASIC?.22:.38;
        double open=1-Math.pow(1-t,3),turn=open*1.7;
        var axis=s.scale(Math.cos(turn)).add(up.scale(Math.sin(turn)));
        var cross=up.scale(Math.cos(turn)).subtract(s.scale(Math.sin(turn)));
        stamp(g,at,axis,cross,small*(.8+open),small*(.8+open),KEHENG_HD_IMPACT,.98*(1-t));
        if(g.age>=.5)stamp(g,at.subtract(d.scale(.025)),cross,axis,small*1.8,small*1.8,KEHENG_HD_ARC,.72*(1-t));
        if(!g.reduced){
            stamp(g,at,d,up,small,small*.8,KEHENG_HD_SPARK,.88*(1-t));
            motes(g,at.add(up.scale(t*.15)),s,up,small*(1+open),g.age,.88*(1-t));
        }
    }
    public static List<Quad> build(AbilityVfxPayload p,float age,boolean reduced){
        if(!p.valid()||age<0||age>=p.life())return List.of();
        if(p.kind()==FLIGHT&&age>=1)return List.of();
        var g=new AbilityMeshBuilder(p,age,reduced);var at=p.from();var end=p.to();var d=direction(at,end);var s=side(d);var up=s.cross(d).normalize();
        var models=new ArrayList<Quad>();double r=p.radius(),time=clock(p,age),phase=time*.035;
        switch(p.kind()){
            case FLIGHT -> {
                var head=at.lerp(end,age);Mesh.MODELS.append(models,reduced?"needle_lod":"needle",head,d,.92*RosterVfxTuning.PROJECTILE_SCALE,KEHENG_PROJECTILE_MODEL,.98f);
                // Small transverse glints cannot run past the confirmed forward endpoint.
                stamp(g,head.subtract(d.scale(.025)),s,up,.08,.08,KEHENG_HD_SPARK,.70);
                if(!reduced)motes(g,head.subtract(d.scale(.23)),s,up,.13,time,.42);
            }
            case TRAIL -> {
                if (phantom(p)) {
                    KehengPhantom.draw(g, p);
                    break;
                }
                if (rewindRibbon(p)) {
                    boolean active = p.angle() == REWIND_STRIKE;
                    double light = active ? 1 - .42 * g.progress : .84;
                    double length = at.distanceTo(end);
                    if (length < 1e-4) {
                        if (active) flat(g, at, r, phase, KEHENG_HD_RING, light);
                        break;
                    }
                    // A continuous core connects the tapered ends of adjacent stream textures.
                    var a = at.subtract(d.scale(.024));
                    var b = end.add(d.scale(.024));
                    int rim = active ? GOLD : TEAL;
                    g.line(a, b, up, active ? .24 : .15, rim, light * .8);
                    g.line(a, b, s, active ? .16 : .09, rim, light);
                    g.line(a.add(0,.012,0), b.add(0,.012,0), up, active ? .10 : .065, WHITE, light);
                    if (length > .3) strip(g, a, b, up, active ? .7 : .42, KEHENG_HD_STREAM, light);
                    if (active) {
                        // A low gold curtain reads from ground level even while the owner is hidden.
                        double height = .24 + .54 * (1 - g.progress);
                        var lift = UP.scale(height * .5);
                        strip(g, at.add(lift), end.add(lift), s, height, KEHENG_HD_VEIL, light * .72);
                    }
                    if (!reduced && length > .8) {
                        double advance = active ? age / 8 : (time % 24) / 24;
                        if (advance < 1)
                            stamp(g, at.lerp(end, advance), s, up, .15, active ? .34 : .2, KEHENG_HD_SPARK, light);
                    }
                    break;
                }
                if(p.angle()>=85&&p.angle()<=90){
                    afterimage(g,p,at,d,s);
                    break;
                }
                if(p.angle()==83||p.angle()==84){
                    rift(g, at, end, s, r, p.angle() == 84);
                    break;
                }
                if(at.distanceToSqr(end)<1E-6)break;double alpha=1-g.progress;
                if(p.variant()==2){
                    for(double sign:new double[]{-1,1})strip(g,at.add(s.scale(.035*sign)),end.add(s.scale(.018*sign)),up,.124,KEHENG_HD_STREAM,.72*alpha);
                    if(!reduced)strip(g,at.add(up.scale(.055)),end.add(up.scale(.03)),s,.082,KEHENG_HD_VEIL,.35*alpha);
                    motes(g,at.lerp(end,.35),s,up,.12,time,.45*alpha);break;
                }
                strip(g,at,end,UP,.25,KEHENG_HD_STREAM,.78*alpha);
                strip(g,at.add(0,.18,0),end.add(0,.34,0),s,.20,KEHENG_HD_VEIL,.46*alpha);
                if(!reduced)strip(g,at.add(0,.50,0),end.add(0,.62,0),s,.14,KEHENG_HD_ARC,.32*alpha);
                for(int i=0;i<(reduced?2:3);i++)flat(g,at.lerp(end,(i+.5)/3).add(0,-.25,0),.12,i*.7,KEHENG_HD_SPARK,.80*alpha);
            }
            case SEAL -> {
                if(p.variant()==0){
                    int stacks=Math.clamp((int)p.angle(),1,2);
                    Vec3 dialCenter=at.add(0,.92,0);
                    double dialR=.42;
                    for(int slot=0;slot<stacks;slot++){
                        double startAngle=slot*(Math.PI*2/3.0)+phase*.25;
                        double span=Math.toRadians(96);
                        slicedArc(g,dialCenter,X,Z,dialR,startAngle,span,.19,stacks==2?.98:.86);
                        double midAngle=startAngle+span*.5;
                        var pip=dialCenter.add(Math.cos(midAngle)*dialR,.06,Math.sin(midAngle)*dialR);
                        var tangent=new Vec3(-Math.sin(midAngle),0,Math.cos(midAngle));
                        stamp(g,pip,tangent,UP,.085,.13,KEHENG_HD_SPARK,stacks==2?.96:.86);
                        g.line(pip.subtract(0,.06,0),pip.add(0,.09,0),tangent,.028,stacks==2?GOLD:TEAL,.92);
                    }
                    if(stacks==2&&!reduced)motes(g,dialCenter.add(0,.08,0),X,Z,.50,time,.38);
                    break;
                }
                if(p.angle()>=WARNING){
                    double elapsed=p.angle()-WARNING+age,connect=Math.clamp((elapsed-1.5)/4.0,0,1);
                    boundary(g,at,r,true,connect);
                    if(connect>0)flat(g,at.add(0,.02,0),r*.86,-phase*.3,KEHENG_HD_ARC,.58*connect);
                    break;
                }
                if(p.variant()==3){
                    flat(g,at,r/.984,0,KEHENG_HD_RING,.62);
                    double remaining=Math.clamp(1.0-(p.angle()+age)/30.0,0.0,1.0);
                    int totalTicks=reduced?6:8;
                    int litTicks=Math.max(1,(int)Math.ceil(totalTicks*remaining));
                    for(int i=0;i<litTicks;i++){
                        double a=i*Math.PI*2/totalTicks;
                        var inner=circle(at,r-.24,a,.04);
                        var outer=circle(at,r-.05,a,.04);
                        g.line(inner,outer,UP,.032,GOLD,.86);
                        var tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
                        stamp(g,outer.add(0,.05,0),tangent,UP,.07,.11,KEHENG_HD_SPARK,.72);
                    }
                    flat(g,at.add(0,.02,0),r*.74,phase*.55,KEHENG_HD_ARC,.32);
                    if(!reduced)motes(g,at.add(0,.03,0),X,Z,r*.58,time,.32);
                    break;
                }
                boundary(g,at,r,false,1);double deploy=Math.clamp((p.angle()+age+1)/6,0,1);
                if(p.variant()==7){
                    double tilt=reduced?.08:.26;
                    for(int i=0;i<12;i++){
                        double a=Math.PI*i/6;
                        var tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
                        var node=circle(at,r-.04,a,.35);
                        g.line(node,node.add(0,i%3==0?1.24:.58,0),tangent,.112,GOLD,.95);
                        stamp(g,node.add(0,.45,0),tangent,UP,.22,.65,KEHENG_HD_SPARK,.86);
                        if(!reduced)slicedArc(g,at.add(0,1.0,0),X,new Vec3(0,tilt,1).normalize(),r-.12,a,.40,.21,.71);
                    }
                    if(!reduced)flat(g,at.add(0,.03,0),r*.9,0,KEHENG_HD_ARC,.55);
                }else if(p.variant()==6){
                    int ribs=reduced?2:4;
                    for(int k=0;k<ribs;k++){
                        double yaw=k*Math.PI/ribs+phase*.22;
                        var axis=new Vec3(Math.cos(yaw),0,Math.sin(yaw));
                        for(int sign:new int[]{-1,1}){
                            var radial=axis.scale(sign);
                            double sweep=deploy*1.53;
                            slicedArc(g,at,radial,UP,r-.09,0,sweep,.63,.76);
                            var tip=at.add(radial.scale((r-.09)*Math.cos(sweep))).add(0,(r-.09)*Math.sin(sweep),0);
                            stamp(g,tip,side(radial),UP,.085,.17,KEHENG_HD_SPARK,.78);
                        }
                    }
                    if(!reduced)flat(g,at.add(0,r*.76*deploy,0),r*.57,-phase,KEHENG_HD_ARC,.55*deploy);
                }else if(p.variant()==5){
                    for(int i=0;i<(reduced?1:2);i++){
                        double angle=i==0?.32:-.28;
                        var tilt=new Vec3(0,Math.sin(angle),Math.cos(angle));
                        double turn=phase*(i==0?1:-1)+i*Math.PI;
                        slicedArc(g,at.add(0,.85,0),X,tilt,r*.84,turn,4.5,.92,.87);
                    }
                }else if(!reduced){
                    for(int i=0;i<3;i++){
                        double turn=i*Math.PI*2/3+phase;
                        var pos=circle(at,r*.86,turn,.38+.16*Math.sin(turn*3));
                        stamp(g,pos,new Vec3(-Math.sin(turn),0,Math.cos(turn)),UP,.17,.4,KEHENG_HD_VEIL,.66);
                    }
                }
                escapement(g,at,r,p.angle()+age,deploy);
            }
            case SHIELD -> {
                for(int i=0;i<3;i++){
                    double a=i*Math.PI*2/3+phase;var radial=new Vec3(Math.cos(a),0,Math.sin(a));var tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
                    var center=at.add(radial.scale(.62)).add(0,.85+i*.06,0);
                    stamp(g,center,tangent,UP,.31,.42,KEHENG_HD_SHIELD,.84);
                    stamp(g,center.add(tangent.scale(.20)),tangent,UP,.06,.11,KEHENG_HD_SPARK,.88);
                    if(!reduced)slicedArc(g,at.add(0,.68+i*.06,0),X,Z,.63,a-1.75,1.75,.21,.83);
                }
            }
            case CHARGE -> {
                if(p.variant()==2 && p.angle()==100){
                    var base=at.add(0,-1.5,0);
                    slicedArc(g,base,d,s,r,-Math.toRadians(50),Math.toRadians(100),.16,.92);
                    for(int side:new int[]{-1,1})
                        g.line(base,base.add(d.yRot((float)Math.toRadians(50*side)).scale(r)),UP,.045,TEAL,.8);
                    break;
                }
                if(p.angle()==NEEDLE_TIP){
                    double focus=Math.clamp(.55+g.progress*.45,0,1);
                    Mesh.MODELS.append(models,"needle_lod",end,d,.58*RosterVfxTuning.PROJECTILE_SCALE,KEHENG_PROJECTILE_MODEL,(float)(.85*focus));
                    strip(g,at,end,up,.07*focus,KEHENG_HD_STREAM,.92);
                    stamp(g,end,s,up,.22*focus,.22*focus,KEHENG_HD_SPARK,.98);
                    stamp(g,at.lerp(end,.35),s,up,.28*(1.15-focus*.35),.28*(1.15-focus*.35),KEHENG_HD_ARC,.82);
                    if(!reduced)motes(g,at.lerp(end,.70),s,up,.24,time,.60);
                    break;
                }
                double length=at.distanceTo(end);
                for(double sign:new double[]{-1,1}){
                    var offset=s.scale(r*sign);
                    var start=at.add(offset);var finish=end.add(offset);
                    strip(g,start,finish,UP,.32,KEHENG_HD_STREAM,.98);
                    strip(g,finish,finish.add(0,2.82,0),d,.42,KEHENG_HD_VEIL,.92);
                    strip(g,start.add(0,2.82,0),finish.add(0,2.82,0),UP,.18,KEHENG_HD_STREAM,.58);
                    int count=reduced?4:9;
                    for(int i=0;i<count;i++){
                        double f=(i+1-(time*.12)%1)/count;
                        var foot=start.lerp(finish,f);
                        double height=.14+.48*Math.sin(f*Math.PI);
                        stamp(g,foot.add(0,height,0),d,UP,.13,height,KEHENG_HD_VEIL,.82);
                        if(!reduced)flat(g,foot,.15,0,KEHENG_HD_SPARK,.84);
                    }
                }
                strip(g,end.subtract(s.scale(r)),end.add(s.scale(r)),UP,.32,KEHENG_HD_STREAM,.96);
                for(int i=0;i<(reduced?1:3);i++){
                    double f=(i+1-(time*.08)%1)/(reduced?1:3);
                    if(f>=1)continue;
                    var hub=at.add(d.scale(length*f)).add(0,1.41,0);
                    stamp(g,hub,s,UP,r,1.41,KEHENG_HD_ARC,.52*Math.sin(f*Math.PI));
                }
            }
            case BEAM -> {
                if(p.angle()==BASIC){
                    strip(g,at,end,up,.18,KEHENG_HD_STREAM,.94);
                    if(!reduced)strip(g,at,end,s,.12,KEHENG_HD_STREAM,.74);
                    stamp(g,at.lerp(end,.72),s,up,.09,.09,KEHENG_HD_SPARK,.65);
                    if(!reduced)motes(g,at.lerp(end,.3),s,up,.13,time,.40);break;
                }
                double t=g.progress,brightness=t<.2?1:Math.pow(1-t,1.5);
                Mesh.MODELS.append(models,reduced?"needle_lod":"needle",end,d,at.distanceTo(end),.72,KEHENG_PROJECTILE_MODEL,(float)brightness);
                strip(g,at,end,up,.62,KEHENG_HD_STREAM,.91*brightness);
                if(!reduced)for(int i=0;i<3;i++){
                    double f=Math.min(1,t*1.65+i*.25);
                    double size=r*(.32+.48*f);
                    stamp(g,at.lerp(end,f),s,up,size,size,KEHENG_HD_ARC,.92*(1-f));
                }
                for(double sign:new double[]{-1,1})
                    strip(g,at.add(s.scale(.12*sign)),end.add(s.scale(.12*sign)),s,.32,KEHENG_HD_VEIL,.66*brightness);
                stamp(g,end.subtract(d.scale(.025)),s,up,.25,.25,KEHENG_HD_IMPACT,.85*brightness);
                if(age>=.75)motes(g,end.subtract(d.scale(.08)),s,up,.34,time,.62*brightness);
            }
            case ARC -> {
                if(p.angle()==100&&p.variant()==2){
                    var center=at.add(0,-.65,0);
                    for(int i=0;i<3;i++)
                        slicedArc(g,center,d,s,r*(.96-.23*i),-Math.toRadians(50),Math.toRadians(100),.28,.94-.2*i);
                    for(int i=-5;i<=5;i++){
                        var ray=d.yRot((float)Math.toRadians(i*10));
                        g.line(center.add(ray.scale(Math.abs(i)==5?0:r-.45)),center.add(ray.scale(r)),UP,.057,GOLD,.9);
                    }
                    break;
                }
                double t=g.progress;
                if(p.angle()==HOVER_RING){
                    int rings=reduced?2:3;
                    for(int i=0;i<rings;i++){
                        double back=i*.24;
                        double ringSize=r*(.78-i*.16);
                        var cPos=at.subtract(d.scale(back));
                        stamp(g,cPos,s,up,ringSize,ringSize,i==0?KEHENG_HD_ARC:KEHENG_HD_RING,(.86-i*.16)*(1-t*.35));
                    }
                    strip(g,at.subtract(d.scale(.56)),at.add(d.scale(.10)),up,.06,KEHENG_HD_STREAM,.78*(1-t*.30));
                    if(!reduced)strip(g,at.subtract(d.scale(.56)),at.add(d.scale(.10)),s,.045,KEHENG_HD_VEIL,.46*(1-t*.30));
                    stamp(g,at.add(d.scale(.08)),s,up,.12,.12,KEHENG_HD_SPARK,.90*(1-t*.30));
                    break;
                }
                if(p.angle()==SHATTER_SPLASH){
                    flat(g,at,r*.94*(.45+t*.55),t*Math.PI*.45,KEHENG_HD_ARC,.82*(1-t));
                    flat(g,at.add(0,.03,0),r*.92,-t*Math.PI*.25,KEHENG_HD_RING,.68*(1-t));
                    for(int i=0;i<(reduced?4:8);i++){
                        double a=i*Math.PI*2/(reduced?4:8)+t*.3;
                        var x=circle(at,r*.88*(.55+t*.45),a,.16*(1-t));
                        stamp(g,x,side(x.subtract(at).normalize()),UP,.09,.15,KEHENG_HD_SPARK,.88*(1-t));
                    }
                    if(!reduced)motes(g,at.add(0,.12,0),X,Z,r*.78,time,.48*(1-t));
                    break;
                }
                if(p.angle()==CALIBRATE_BEAM){
                    stamp(g,at,s,up,r*.95,r*.95,KEHENG_HD_ARC,.88*(1-t));
                    stamp(g,at,s,up,r*.55,r*.55,KEHENG_HD_SPARK,.92*(1-t));
                    if(!reduced)motes(g,at,s,up,r*.95,time,.55*(1-t));break;
                }
                flat(g,at,r*.94,t*Math.PI*.35,KEHENG_HD_ARC,.66*(1-t));
                for(int i=0;i<(reduced?3:6);i++){
                    double a=t*Math.PI*2+i*Math.PI*2/(reduced?3:6);var x=circle(at,r*.88,a,.35+t*.35);
                    stamp(g,x,side(x.subtract(at).normalize()),UP,.075,.14,KEHENG_HD_SPARK,.9*(1-t));
                }
                if(!reduced)motes(g,at.add(0,.15,0),X,Z,r*.68,time,.40*(1-t));
            }
            case BURST -> {
                if(p.angle()>=CUT&&p.angle()<=RIFT_ECHO){
                    strike(g,p,at,d,s,up);
                    break;
                }
                if(p.angle()==SHIELD_EXPIRE)break;
                double t=g.progress;
                if(p.angle()==SHIELD_BREAK){
                    for(int i=0;i<3;i++){
                        double a=i*Math.PI*2/3+phase;var tangent=new Vec3(-Math.sin(a),0,Math.cos(a));var center=circle(at,.62,a,.85).add(tangent.scale(t*.38));
                        stamp(g,center,tangent,UP,.23*(1-t*.4),.30,KEHENG_HD_SHIELD,.68*(1-t));
                        motes(g,center,tangent,UP,.34,time,.72*(1-t));
                    }break;
                }
                if(p.angle()==GRAZE_FLASH){
                    strip(g,at.subtract(d.scale(.32)),at.add(d.scale(.32)),up,.08,KEHENG_HD_STREAM,.92*(1-t));
                    stamp(g,at.add(s.scale(.14*(1+t*.4))),s,up,.24,.24,KEHENG_HD_SPARK,.96*(1-t));
                    stamp(g,at,s,up,.36*(1+t*.35),.36*(1+t*.35),KEHENG_HD_ARC,.76*(1-t));
                    if(!reduced)motes(g,at,s,up,.46,time,.58*(1-t));break;
                }
                if(p.angle()==SHATTER_BURST){
                    stamp(g,at,s,up,.48*(1+t*.4),.48*(1+t*.4),KEHENG_HD_IMPACT,.95*(1-t*.5));
                    stamp(g,at,s,up,.68*(1+t*.3),.68*(1+t*.3),KEHENG_HD_ARC,.75*(1-t));
                    for(int i=0;i<(reduced?3:6);i++){
                        double a=i*Math.PI*2/(reduced?3:6)+t*.4;var x=circle(at,.45*(.4+t*.6),a,.1*(1-t));
                        stamp(g,x,side(x.subtract(at).normalize()),UP,.08,.14,KEHENG_HD_SPARK,.90*(1-t));
                    }
                    if(!reduced)motes(g,at,s,up,.72,time,.78*(1-t));break;
                }
                if(p.angle()==NATURAL_END||p.angle()==INTERRUPTED_END){
                    boolean natural=p.angle()==NATURAL_END;
                    double size=r*(natural?Math.max(.04,1-t*1.6):1+.08*t);
                    flat(g,at,size,phase,KEHENG_HD_ARC,.60*(1-t));
                    if(p.variant()==6)for(int i=0;i<(reduced?3:5);i++){
                        double a=i*Math.PI*2/(reduced?3:5);var x=circle(at,r*Math.sqrt(Math.max(0,1-(1-t)*(1-t))),a,r*(1-t));
                        stamp(g,x,new Vec3(-Math.sin(a),0,Math.cos(a)),UP,.12,.24,KEHENG_HD_VEIL,.48*(1-t));
                    }
                    if(natural&&p.variant()==5&&t>.5)stamp(g,at.add(0,.32,0),X,UP,.055,.25,KEHENG_HD_STREAM,.8*(1-t));
                    motes(g,at.add(0,.12,0),X,Z,Math.max(.2,size*.8),time,.75*(1-t));break;
                }
                if(p.variant()==0&&p.angle()==3){
                    stamp(g,at,s,up,.32,.32,KEHENG_HD_IMPACT,.95*(1-t));
                    if(age>=.5)stamp(g,at,s,up,.44,.44,KEHENG_HD_ARC,.64*(1-t));
                    for(int i=0;i<3;i++){
                        double a=i*Math.PI*2/3.0+t*.35;
                        var x=circle(at,.34*(.6+t*.5),a,0);
                        stamp(g,x,side(x.subtract(at).normalize()),UP,.09,.14,KEHENG_HD_SPARK,.94*(1-t));
                    }
                    motes(g,at.add(up.scale(t*.1)),s,up,.46,time,.82*(1-t));break;
                }
                contact(g,p,at,d,s,up);
            }
        }
        models.addAll(g.result());return RosterVfxTuning.brighten(models);
    }
}
