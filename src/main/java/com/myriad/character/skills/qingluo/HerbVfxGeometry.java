package com.myriad.character.skills.qingluo;

import com.myriad.character.ability.AbilityMeshBuilder;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.Vec3;

import java.util.List;

import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;
import static com.myriad.character.ability.FrostHerbLayers.*;

public final class HerbVfxGeometry {
    public static final int THEME = 7;

    public static boolean persistent(AbilityVfxPayload p) {
        return p.theme() == THEME && p.instance() > 0 && (p.kind() == SEAL || p.kind() == BEAM || p.kind() == SHIELD);
    }

    public static boolean refreshed(AbilityVfxPayload p) {
        return persistent(p) || (p.theme() == THEME && p.kind() == CHARGE && p.variant() == 1 && !p.personal());
    }

    public static boolean replaces(AbilityVfxPayload next, AbilityVfxPayload old) {
        if (next.theme() != THEME || old.theme() != THEME || next.owner() != old.owner()
                || next.variant() != old.variant() || next.kind() != old.kind()) return false;
        if (next.kind() == CHARGE) return !next.personal() && !old.personal() && next.variant() == 1;
        return persistent(next) && next.instance() == old.instance();
    }

    /**
     * Bud SEAL angle encoding (kept strictly within AbilityVfxPayload.valid()'s [0..363] bound).
     * Unprotected bud (growth 0..100): [2..102]; protected bud (growth 0..100): [103..203].
     */
    public static final int BUD_ANGLE_BASE = 2;
    public static final int BUD_PROTECTED_FLAG = 101;

    public static final int ANGLE_BUD_BLOOM = 210;
    public static final int ANGLE_BUD_STOMP = 211;
    public static final int ANGLE_BUD_GROWTH = 212;
    public static final int ANGLE_WARD_RING = 220;
    public static final int ANGLE_OVERDRAFT_RING = 221;
    public static final int ANGLE_SURVIVE_BURST = 222;
    public static final int ANGLE_THREAD_TETHER = 230;
    public static final int ANGLE_THREAD_RELAY = 231;
    public static final int ANGLE_THREAD_RESCUE = 232;

    private static final int TINT_WARM_OVERDRAFT = 0xFFB05C;
    private static final int TINT_OVERDRAFT_CORE = 0xFFE394;
    private static final int TINT_OVERDRAFT_CRIMSON = 0xFF7B42;
    private static final int TINT_RIPE_HEART = 0xFFF4B0;
    private static final int TINT_RIPE_CORE = 0xFFF9D6;
    private static final int TINT_WITHERED_LEAF = 0x8F7E58;
    private static final int TINT_PROTECT_RIM = 0xB8F5D4;
    private static final int TINT_WARD_JADE = 0xA8F5C8;
    private static final int TINT_WARD_CORE = 0xD8FFF0;
    private static final int TINT_ARRAY_PULSE = 0xB8F0D2;

    private HerbVfxGeometry() {}

    private static void tintedRim(AbilityMeshBuilder b, Vec3 at, double radius, int material,
                                  double ticks, int tint, double alpha) {
        b.frame(at, X, Z, radius, radius, material, (int) ticks, tint, alpha);
    }

    public static int encodeBudAngle(float growth, boolean immuneToStomp) {
        int pct = SpiritBuds.ripe(growth) ? 100 : Math.clamp((int) growth, 0, 99);
        return BUD_ANGLE_BASE + (immuneToStomp ? BUD_PROTECTED_FLAG : 0) + pct;
    }

    public static boolean isBudSeal(AbilityVfxPayload p) {
        if (p.kind() != SEAL) return false;
        int code = Math.round(p.angle());
        int max = BUD_ANGLE_BASE + BUD_PROTECTED_FLAG + 100;
        return (p.variant() == 3 || p.variant() == 2 || p.variant() == 5)
                && code >= BUD_ANGLE_BASE && code <= max;
    }

    /** Two crossed planes keep the moving droplet visible along and across the thread. */
    private static void drop(AbilityMeshBuilder b, Vec3 at, Vec3 along, Vec3 right, Vec3 up,
                             double size, int tint, double clock) {
        b.plane(at, along, up, size * .72, size, 0, tint, .94);
        b.plane(at, right, up, size * .65, size, 0, tint, .92);
        b.frame(at, along, up, size * 3.0, size * 3.6, HERB_HD_DEW, (int)clock, tint, .88);
    }

    public static List<Quad> build(AbilityVfxPayload p, float age, boolean reduced) {
        var b = new AbilityMeshBuilder(p,age,reduced,maxQuads(p));
        Vec3 at=p.from(),end=p.to(),forward=direction(at,end),right=side(forward);
        double r=p.kind()==TRAIL&&p.angle()==270?p.radius():Math.max(.28,p.radius()),clock=p.started()+(double)age;
        switch(p.kind()){
            case FLIGHT -> {
                if (at.distanceToSqr(end)<1e-8) break;
                Vec3 head=at.lerp(end,Math.clamp(age,0,1));
                Vec3 up=right.cross(forward);
                com.myriad.character.ability.FrostHerbModels.herb(b,head,forward,p.variant(),clock);
                Vec3 tail=head.subtract(forward.scale(p.variant()==0?1.02:1.46));
                Vec3 heel=head.subtract(forward.scale(.25));
                ribbon(b,tail,heel,right,.14,HERB_HD_THREAD,clock,.90);
                ribbon(b,tail,heel,up,.19,HERB_HD_VINE,clock*.60+1,.84);
                b.frame(head.subtract(forward.scale(.32)),right,up,.25,.20,HERB_HD_DEW,(int)(clock*.83),.76);
                if(!reduced)b.frame(tail.lerp(heel,.54),forward,up,.44,.28,HERB_HD_LEAF,(int)(clock*.68),.73);
            }
            case BEAM,TRAIL -> {
                Vec3 up=right.cross(forward).normalize();
                Vec3 offset=up.scale(.046);
                int code=Math.round(p.angle());
                boolean isRelay=p.kind()==BEAM&&code==ANGLE_THREAD_RELAY;
                boolean isRescue=p.kind()==BEAM&&code==ANGLE_THREAD_RESCUE;
                boolean isTether=p.kind()==BEAM&&(code==ANGLE_THREAD_TETHER||(p.variant()==5&&!isRelay&&!isRescue));
                if (isRescue) {
                    ribbon(b,at,end,right,.24,HERB_HD_THREAD,clock,.96);
                    ribbon(b,at.add(offset),end.add(offset),up,.19,HERB_HD_VINE,clock*.9+1,.92);
                    if(at.distanceToSqr(end)>1e-6){
                        b.line(at,end,UP,.042,TINT_RIPE_HEART,.98);
                        Vec3 mid=at.lerp(end,.5);
                        double t=reduced ? 1 : Math.min(1,b.progress*1.35);
                        Vec3 fromBead=at.lerp(mid,t);
                        Vec3 toBead=end.lerp(mid,t);
                        b.frame(fromBead,right,up,.26,.30,HERB_HD_DEW,(int)clock,TINT_RIPE_HEART,.96);
                        b.frame(toBead,right,up,.24,.28,HERB_HD_PETAL,(int)clock+1,TINT_WARD_JADE,.94);
                        // Gold calyx opens across the thread and keeps a visible core from the side.
                        double open = reduced ? .75 : Math.sin(Math.PI * b.progress);
                        drop(b, mid, forward, right, up, .11 + .05 * open, TINT_RIPE_HEART, clock);
                        for (int i = 0; i < 4; i++) {
                            double angle = i * Math.PI / 2;
                            Vec3 ray = up.scale(Math.cos(angle)).add(right.scale(Math.sin(angle)));
                            Vec3 tip = mid.add(ray.scale(.20 + .25 * open));
                            b.line(mid, tip, forward, .048, TINT_RIPE_HEART, .94);
                            b.frame(tip, forward, ray, .16, .25, HERB_HD_PETAL, (int)clock + i, TINT_RIPE_HEART, .94);
                        }
                        double flash=.36+.22*(1-b.progress);
                        b.frame(mid,right,up,flash,flash,HERB_HD_PETAL,(int)(clock*.8),TINT_RIPE_HEART,.94);
                        if(!reduced){
                            b.frame(mid,forward,up,flash*.92,flash*.92,HERB_HD_DEW,(int)clock,TINT_RIPE_HEART,.88);
                        }
                    }
                } else if (isRelay) {
                    ribbon(b,at,end,right,.11,HERB_HD_THREAD,clock,.92);
                    ribbon(b,at.add(offset),end.add(offset),up,.08,HERB_HD_VINE,clock*.8+2,.78);
                    if(at.distanceToSqr(end)>1e-6){
                        b.line(at,end,UP,.024,TINT_WARD_CORE,.96);
                        int waves=reduced?1:3;
                        for(int i=0;i<waves;i++){
                            double advance=reduced ? .72 : ((clock+i*4)%12)/12.0;
                            Vec3 bead=at.lerp(end,advance);
                            drop(b, bead, forward, right, up, .064, TINT_WARD_CORE, clock + i);
                            Vec3 tail = bead.subtract(forward.scale(.24));
                            b.line(tail.add(up.scale(.115)), bead, right, .043, TINT_WARD_JADE, .96);
                            b.line(tail.subtract(up.scale(.115)), bead, right, .043, TINT_WARD_JADE, .96);
                        }
                    }
                } else if (isTether) {
                    // Dual-end converging tether: beads flow from BOTH ends toward midpoint dew-knot
                    ribbon(b,at,end,right,.128,HERB_HD_THREAD,clock,.93);
                    ribbon(b,at.add(offset),end.add(offset),up,.09,HERB_HD_THREAD,clock*.72+2,.80);
                    if(at.distanceToSqr(end)>1e-6){
                        b.line(at,end,UP,.020,0xE8F5B8,.96);
                        Vec3 mid=at.lerp(end,.5);
                        double advance=reduced ? .52 : (clock%14)/14.0;
                        Vec3 beadA=at.lerp(mid,advance);
                        Vec3 beadB=end.lerp(mid,advance);
                        drop(b, beadA, forward, right, up, .065, TINT_WARD_JADE, clock);
                        drop(b, beadB, forward, right, up, .065, TINT_WARD_JADE, clock+2);
                        b.line(at, end, right, .022, TINT_WARD_JADE, .81);
                        double knot=.21+.05*Math.sin(clock*.35);
                        b.frame(mid,right,up,knot,knot,HERB_HD_DEW,(int)clock,TINT_WARD_JADE,.92);
                        if(!reduced){
                            b.frame(mid,forward,up,knot*.85,knot*.85,HERB_HD_PETAL,(int)(clock*.7),TINT_WARD_CORE,.82);
                        }
                    }else {
                        b.frame(at,X,UP,.28,.34,HERB_HD_DEW,(int)clock,.87);
                    }
                } else {
                    ribbon(b,at,end,right,r,HERB_HD_THREAD,clock,.93);
                    ribbon(b,at.add(offset),end.add(offset),up,r*.78,HERB_HD_VINE,clock*.72+2,.78);
                    if (p.kind()==BEAM) {
                        if(at.distanceToSqr(end)>1e-6){
                            b.line(at,end,UP,.021,0xE8F5B8,.96);
                            double advance=reduced ? .52 : (clock%14)/14.0;
                            Vec3 bead=at.lerp(end,advance);
                            b.frame(bead,right,up,.18,.22,HERB_HD_DEW,(int)clock,.93);
                        }else {
                            b.frame(at,X,UP,.28,.34,HERB_HD_DEW,(int)clock,.87);
                        }
                    } else {
                        chips(b,end,r*1.8,.28,HERB_HD_PETAL,clock,3,.58);
                    }
                }
            }
            case SEAL -> field(b,p,at,r,clock);
            case SHIELD -> canopy(b,p,at,r,clock);
            case CHARGE -> {
                int count=p.variant()==1?(int)Math.clamp(Math.round(p.radius()),1,3):3;
                double step=Math.PI*2.0/Math.max(1,count);
                for (int i=0;i<count;i++){
                    double a=clock*.14+i*step;
                    Vec3 point=circle(at,.68,a,.86+.12*Math.sin(clock*.11+i*1.3));
                    Vec3 tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
                    b.frame(point,tangent,UP,.17,.24,HERB_HD_DEW,(int)clock+i,.94);
                    b.frame(point.add(0,-.09,0),tangent,UP,.18,.19,HERB_HD_LEAF,(int)(clock*.57)+i,.80);
                }
            }
            case BURST -> flourish(b,p,at,r,clock);
            case PILLAR -> flourish(b,p,end,r,clock);
            case ARC -> {
                Vec3 point=at.add(forward.scale(.36));
                b.frame(point,right,UP,.36,.49,HERB_HD_LEAF,(int)clock,.84);
                b.frame(point.add(forward.scale(.048)),forward,UP,.63,.37,HERB_HD_VINE,(int)(clock*.65),.92);
                chips(b,point,r*.77,.72,HERB_HD_DEW,clock,5,.84);
            }
            default -> {
                rim(b,at,r,HERB_HD_RIM,clock*.32,.92);
                chips(b,at,r*.85,.5,HERB_HD_DEW,clock,4,.84);
            }
        }
        return b.result();
    }

    private static void field(AbilityMeshBuilder b,AbilityVfxPayload p,Vec3 at,double r,double clock){
        if(isBudSeal(p)){
            drawBud(b,p,at,clock);
            return;
        }
        if((p.variant()==2||p.variant()==5)&&p.angle()<359){
            b.frame(at.add(0,.20,0),X,UP,r*.62,.36,HERB_HD_LEAF,(int)clock,.91);
            b.frame(at.add(0,.46,0),Z,UP,r*.46,.29,HERB_HD_DEW,(int)(clock*.78),.80);
            return;
        }
        boolean warning=p.angle()==359;
        double expand=(p.variant()==4 || p.variant()==6) ? 1 : Math.min(1,.77+b.progress*(p.life()>35?2.5:.30));
        int border=p.variant()==6||p.variant()==4 ? HERB_HD_GROVE_BORDER : HERB_HD_RIM;
        rim(b,at,r*expand,border,clock*.36,warning?.68:.95);
        rim(b,at.add(0,.024,0),r*expand*.89,HERB_HD_RIM,clock*.51+2,warning?.36:p.variant()==4?.58:.67);
        if(warning)return;
        if(p.variant()==4||p.variant()==6||p.variant()==7){
            int count=b.reduced?4:p.variant()==6?9:7;
            for(int i=0;i<count;i++){
                double angle=i*Math.PI*2/count+.11;
                Vec3 tangent=new Vec3(-Math.sin(angle),0,Math.cos(angle));
                double height=p.variant()==7?.62+b.progress*.62:p.variant()==6?.40+(i%3)*.16:.25;
                Vec3 point=circle(at,r*.85*expand,angle,height*.81);
                int foliage=p.variant()==6 ? HERB_HD_SPROUT : HERB_HD_LEAF;
                b.frame(point,tangent,UP,.36+r*.032,height,foliage,(int)(clock*.6+i),p.variant()==7?.78:.67);
                if(!b.reduced) b.frame(point.add(0,height*.74,0),tangent,UP,.34,.30,
                        p.variant()==6?HERB_HD_PETAL:HERB_HD_DEW,(int)(clock*.82+i),.63);
            }
        }else{
            chips(b,at,r,.53,HERB_HD_DEW,clock,4,.90);
        }
    }

    private static void drawBud(AbilityMeshBuilder b,AbilityVfxPayload p,Vec3 at,double clock){
        int raw=Math.round(p.angle())-BUD_ANGLE_BASE;
        boolean protectedBud=raw>=BUD_PROTECTED_FLAG;
        int growthPct=Math.clamp(protectedBud?raw-BUD_PROTECTED_FLAG:raw,0,100);
        double g=growthPct/100.0;
        boolean ripe=growthPct>=100;
        // Ground silhouette & settlement boundary (always visible against grass/flowers/riverbanks)
        double baseRadius=ripe?1.04:.54+.24*g;
        if(ripe){
            tintedRim(b,at.add(0,.04,0),baseRadius,HERB_HD_RIM,clock*.32,TINT_RIPE_HEART,.94);
            if(!b.reduced){
                rim(b,at.add(0,.06,0),baseRadius*.76,HERB_HD_RIM,clock*.45+1,.66);
            }
        } else {
            rim(b,at.add(0,.035,0),baseRadius,HERB_HD_RIM,clock*.28,.66+.16*g);
        }
        if(protectedBud){
            // Unripe only: spawn grace, array or grove. Ripe buds always trigger on enemy contact.
            tintedRim(b,at.add(0,.07,0),baseRadius+.24,HERB_HD_GROVE_BORDER,clock*.42,TINT_PROTECT_RIM,.96);
            if(!b.reduced){
                for(int i=0;i<4;i++){
                    double a=i*Math.PI*.5+clock*.03;
                    Vec3 pt=circle(at,baseRadius+.18,a,.30);
                    Vec3 tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
                    Vec3 inward=new Vec3(-Math.cos(a),0,-Math.sin(a));
                    Vec3 lean=UP.add(inward.scale(.24)).normalize();
                    b.frame(pt,tangent,lean,.26,.34,HERB_HD_LEAF,(int)(clock*.4)+i,TINT_PROTECT_RIM,.86);
                }
            }
        }
        // Progressive leaf unfolding: cupped inward at 0% (-0.22) -> open crown at 100% (+0.75)
        double lift=.18+.24*g+.035*Math.sin(clock*.18);
        int petals=b.reduced?(ripe?3:2):(ripe?6:4);
        double spread=.12+.44*g;
        double tiltOut=-.22+.97*g;
        double leafW=.19+.18*g;
        double leafH=.26+.20*g;
        for(int i=0;i<petals;i++){
            double a=i*Math.PI*2/petals+clock*(ripe?.035:.015);
            Vec3 radial=new Vec3(Math.cos(a),0,Math.sin(a));
            Vec3 tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
            Vec3 lean=UP.add(radial.scale(tiltOut)).normalize();
            Vec3 pt=circle(at,spread,a,lift+.08);
            int mat=ripe&&i%2==0?HERB_HD_PETAL:HERB_HD_LEAF;
            b.frame(pt,tangent,lean,leafW,leafH,mat,(int)(clock*.5)+i,ripe?.94:.86);
        }
        // Ripe glowing flower heart (raised to y+0.62 with 3D faceted golden core + crossed dew/petal planes; kept in reduced-motion)
        if(ripe){
            Vec3 heart=at.add(0,.62+.045*Math.sin(clock*.22),0);
            double coreScale=.15+.025*Math.sin(clock*.32);
            // Faceted luminous golden-cream heart core (material 0 glow so it pops brightly over grass/flowers/riverbanks from all angles)
            b.plane(heart,X,UP,coreScale,coreScale*1.18,0,TINT_RIPE_CORE,.96);
            b.plane(heart,Z,UP,coreScale,coreScale*1.18,0,TINT_RIPE_HEART,.94);
            b.plane(heart,X,Z,coreScale*1.25,coreScale*1.25,0,TINT_RIPE_HEART,.88);
            b.frame(heart,X,UP,.34,.38,HERB_HD_DEW,(int)clock,TINT_RIPE_HEART,.96);
            b.frame(heart,Z,UP,.32,.36,HERB_HD_PETAL,(int)(clock*.8),TINT_RIPE_HEART,.92);
            if(!b.reduced){
                b.frame(heart.add(0,.10,0),X,Z,.32,.32,HERB_HD_DEW,(int)clock,TINT_RIPE_HEART,.86);
            }
        } else {
            // Central sprout bud core inside cupped leaves (crossed for multi-angle legibility)
            Vec3 core=at.add(0,.28+.16*g,0);
            b.frame(core,X,UP,.18+.10*g,.24+.14*g,HERB_HD_SPROUT,(int)(clock*.65),.90);
            b.frame(core,Z,UP,.17+.10*g,.23+.13*g,HERB_HD_SPROUT,(int)(clock*.65)+1,.84);
            if(!b.reduced){
                b.frame(core.add(0,.10,0),X,UP,.16+.08*g,.18+.08*g,HERB_HD_DEW,(int)(clock*.72),.78);
            }
        }
    }

    private static void canopy(AbilityMeshBuilder b,AbilityVfxPayload p,Vec3 at,double r,double clock){
        int variant=p.variant();
        int code=Math.round(p.angle());
        if(code==ANGLE_WARD_RING){
            // Steady, closed jade lantern/canopy ring around the sole WARDED BorrowedLife target (continuous clock phase)
            tintedRim(b,at.add(0,.05,0),r+.16,HERB_HD_GROVE_BORDER,clock*.24,TINT_WARD_JADE,.95);
            tintedRim(b,at.add(0,1.08,0),r+.08,HERB_HD_RIM,clock*.18,TINT_WARD_CORE,.84);
            b.ring(at.add(0,.09,0),r+.10,.055,TINT_WARD_JADE,.70);
            int count=b.reduced?3:6;
            for(int i=0;i<count;i++){
                double angle=i*Math.PI*2/count+clock*.038;
                Vec3 tangent=new Vec3(-Math.sin(angle),0,Math.cos(angle));
                Vec3 inward=new Vec3(-Math.cos(angle),0,-Math.sin(angle));
                Vec3 lean=UP.add(inward.scale(.34)).normalize();
                Vec3 point=circle(at,r+.16,angle,.92);
                b.frame(point,tangent,lean,.36,.64,HERB_HD_LEAF,(int)(clock*.4+i),TINT_WARD_JADE,.92);
                if(!b.reduced) b.frame(point.subtract(inward.scale(.03)).add(0,.14,0),tangent,lean,.26,.40,
                        HERB_HD_DEW,(int)(clock*.7+i),TINT_WARD_CORE,.82);
            }
            return;
        }
        if(code==ANGLE_OVERDRAFT_RING){
            // Urgent pulsing warm amber/gold/crimson countdown ring around the OVERDRAFT target (continuous clock phase, no green rim!)
            double wave=b.reduced ? 0 : Math.sin(clock*.53);
            double pulse=0.88+0.16*wave;
            double ringR=(r+.18)*pulse;
            double lift=b.reduced ? .10 : 0.06+0.10*Math.abs(Math.sin(clock*.52));
            int rimTint=wave>0.25?TINT_OVERDRAFT_CRIMSON:TINT_WARM_OVERDRAFT;
            tintedRim(b,at.add(0,lift,0),ringR,HERB_HD_RIM,clock*.85,rimTint,.96);
            tintedRim(b,at.add(0,1.16+.12*wave,0),ringR*.92,HERB_HD_GROVE_BORDER,clock*.95,TINT_WARM_OVERDRAFT,.88);
            // Pure glowing amber-crimson & bright gold rings (material 0) so color contrast vs calm jade WARD is unmistakable
            b.ring(at.add(0,lift+.04,0),ringR*.92,.095,rimTint,.96);
            b.ring(at.add(0,1.18+.12*wave,0),ringR*.82,.075,TINT_OVERDRAFT_CORE,.92);
            int count=b.reduced?3:6;
            for(int i=0;i<count;i++){
                double angle=i*Math.PI*2/count+(b.reduced ? 0 : clock*.17);
                Vec3 tangent=new Vec3(-Math.sin(angle),0,Math.cos(angle));
                Vec3 inward=new Vec3(-Math.cos(angle),0,-Math.sin(angle));
                Vec3 lean=UP.add(inward.scale(.45)).normalize();
                Vec3 point=circle(at,ringR,angle,.82+(b.reduced ? 0 : .18*Math.sin(clock*.52+i)));
                int petalTint=i%2==0?TINT_WARM_OVERDRAFT:TINT_OVERDRAFT_CRIMSON;
                b.frame(point,tangent,lean,.34,.58,HERB_HD_PETAL,(int)(clock*.9+i),petalTint,.95);
                // Separated ember ticks read edge-on even when the two horizontal rings overlap.
                b.plane(point, tangent, UP, .042, .14, 0, TINT_OVERDRAFT_CORE, .91);
                if(!b.reduced) b.frame(point.add(0,.22,0),tangent,lean,.22,.32,
                        HERB_HD_DEW,(int)(clock+i),TINT_OVERDRAFT_CORE,.88);
            }
            return;
        }
        int count=b.reduced?3:4;
        double width=variant==7?.24:variant==5?.29:.32;
        for(int i=0;i<count;i++){
            double angle=i*Math.PI*2/count+clock*.054;
            Vec3 tangent=new Vec3(-Math.sin(angle),0,Math.cos(angle));
            Vec3 inward=new Vec3(-Math.cos(angle),0,-Math.sin(angle));
            Vec3 lean=UP.add(inward.scale(variant==7?.43:.25)).normalize();
            Vec3 point=circle(at,r+.13,angle,variant==7?.32+.07*(i%2):.73);
            b.frame(point,tangent,lean,width,variant==7?.27:.51,HERB_HD_LEAF,(int)(clock*.54+i),.90);
            b.frame(point.subtract(inward.scale(.027)).add(0,.17,0),tangent,lean,width*.76,variant==7?.21:.48,
                    HERB_HD_DEW,(int)(clock*.85+i),.77);
        }
    }

    private static void flourish(AbilityMeshBuilder b,AbilityVfxPayload p,Vec3 at,double r,double clock){
        int code=Math.round(p.angle());
        if(code==1){
            // Minimal silent dissipate for expired/replaced/wind-blocked seeds (no heal dew, no bloom ring)
            int count=b.reduced?2:3;
            for(int i=0;i<count;i++){
                double a=i*2.1+clock*.08;
                Vec3 pt=circle(at,r*(.35+b.progress*.55),a,.18+b.progress*.28);
                b.frame(pt,new Vec3(-Math.sin(a),0,Math.cos(a)),UP,.16,.18,HERB_HD_LEAF,(int)clock+i,TINT_WITHERED_LEAF,.48);
            }
            return;
        }
        if(code==ANGLE_BUD_BLOOM){
            // Outward-expanding 4.5b blossom ring with staggered per-layer timing:
            // (1) quick golden core flash (0..0.55), (2) fast-outward settlement ring (0..0.85), (3) trailing petals & dew (0.12..1.0)
            double coreAlpha=Math.clamp(1.0-b.progress*1.65,0,1);
            double ringT=Math.min(1,b.progress*1.18);
            double easeRing=1-Math.pow(1-ringT,2.2);
            double reach=r*(.22+.78*easeRing);
            rim(b,at.add(0,.06,0),reach,HERB_HD_GROVE_BORDER,clock*.6,.96);
            tintedRim(b,at.add(0,.12,0),reach*.82,HERB_HD_RIM,clock*.48+1,TINT_RIPE_HEART,.82*(1-b.progress*.25));
            if(coreAlpha>0.02){
                Vec3 flashPos=at.add(0,.46+b.progress*.45,0);
                double fw=.48+.42*(1-coreAlpha);
                b.plane(flashPos,X,UP,fw*.45,fw*.52,0,TINT_RIPE_CORE,coreAlpha*.92);
                b.plane(flashPos,Z,UP,fw*.45,fw*.52,0,TINT_RIPE_HEART,coreAlpha*.88);
                b.frame(flashPos,X,UP,fw,fw*1.08,HERB_HD_DEW,(int)clock,TINT_RIPE_HEART,coreAlpha*.94);
            }
            if(!b.reduced&&b.progress>=0.10){
                double trailT=Math.clamp((b.progress-.10)/.90,0,1);
                double petalAlpha=.92*(1-trailT*.35);
                int count=10;
                for(int i=0;i<count;i++){
                    double a=i*Math.PI*2/count+trailT*.38;
                    Vec3 pt=circle(at,reach*.88,a,.22+trailT*.95);
                    Vec3 tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
                    b.frame(pt,tangent,UP,.34,.38,i%2==0?HERB_HD_PETAL:HERB_HD_LEAF,(int)(clock*.8+i),petalAlpha);
                }
                chips(b,at,reach*.76,1.15,HERB_HD_PETAL,clock,6,.82*(1-trailT*.3));
            }
            return;
        }
        if(code==ANGLE_BUD_STOMP){
            // Withered/broken leaf burst on enemy stomp of unripe bud (staggered scatter & drop, no heal dew, no bloom ring)
            double ease=1-Math.pow(1-b.progress,2);
            int count=b.reduced?3:6;
            for(int i=0;i<count;i++){
                double a=i*Math.PI*2/count+.25;
                double stagger=Math.clamp(b.progress*1.15-(i%3)*.06,0,1);
                Vec3 pt=circle(at,r*(.28+.68*ease),a,Math.max(.06,.50-stagger*.42));
                Vec3 tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
                Vec3 tilt=UP.add(Math.cos(a)*.55,0,Math.sin(a)*.55).normalize();
                b.frame(pt,tangent,tilt,.24,.22,HERB_HD_LEAF,(int)(clock*.7+i),TINT_WITHERED_LEAF,.88*(1-stagger*.35));
            }
            return;
        }
        if(code==ANGLE_BUD_GROWTH){
            // Localized upward growth pulse on accelerateNear / R-A 24b maturation (ring first, rising sprouts staggered)
            double ringT=Math.min(1,b.progress*1.3);
            tintedRim(b,at.add(0,.05,0),Math.min(1.05,.42+.52*ringT),HERB_HD_RIM,clock*.5,TINT_PROTECT_RIM,.80*(1-b.progress*.3));
            int count=b.reduced?2:5;
            for(int i=0;i<count;i++){
                double localT=Math.clamp((b.progress-i*.05)/.80,0,1);
                if(localT<=0)continue;
                double a=i*Math.PI*2/count+localT*1.6;
                Vec3 pt=circle(at,.38+.20*(1-localT),a,.14+localT*.98+(i%2)*.14);
                Vec3 tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
                b.frame(pt,tangent,UP,.20,.28,i%2==0?HERB_HD_SPROUT:HERB_HD_DEW,(int)(clock*.75+i),.90*(1-localT*.25));
            }
            return;
        }
        if(code==ANGLE_SURVIVE_BURST){
            // Uplifting restoration flourish emitted on BorrowedLife survival ONLY (staggered ground wave -> rising ring -> golden-jade crown)
            double baseT=Math.min(1,b.progress*1.25);
            double reach=r*(.40+.60*(1-Math.pow(1-baseT,2)));
            tintedRim(b,at.add(0,.08,0),reach,HERB_HD_GROVE_BORDER,clock*.5,TINT_WARD_JADE,.96);
            double liftT=Math.clamp((b.progress-.08)/.92,0,1);
            if(liftT>0){
                tintedRim(b,at.add(0,.30+liftT*1.05,0),reach*.72,HERB_HD_RIM,clock*.65,TINT_RIPE_HEART,.92*(1-liftT*.25));
            }
            int count=b.reduced?4:8;
            for(int i=0;i<count;i++){
                double localT=Math.clamp((b.progress-(i%4)*.05)/.85,0,1);
                if(localT<=0)continue;
                double a=i*Math.PI*2/count+localT*.55;
                Vec3 pt=circle(at,reach*.65,a,.22+localT*1.45);
                Vec3 tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
                b.frame(pt,tangent,UP,.30,.42,i%2==0?HERB_HD_DEW:HERB_HD_PETAL,(int)(clock*.8+i),TINT_RIPE_HEART,.95*(1-localT*.2));
            }
            return;
        }
        // E-A HeartPillArray 1s shield refresh pulse: clean low-profile jade floor ripple that keeps the 2 buds clear
        if(p.variant()==4&&p.anchor()<0){
            double reach=r*(.52+.48*b.progress);
            tintedRim(b,at.add(0,.05,0),reach,HERB_HD_RIM,clock*.55,TINT_ARRAY_PULSE,.86);
            b.ring(at.add(0,.08,0),reach,.14,TINT_WARD_CORE,.72*(1-b.progress*.45));
            if(!b.reduced){
                for(int i=0;i<6;i++){
                    double a=i*Math.PI/3+clock*.05;
                    Vec3 pt=circle(at,reach*.95,a,.18+b.progress*.24);
                    b.frame(pt,new Vec3(-Math.sin(a),0,Math.cos(a)),UP,.18,.22,HERB_HD_DEW,(int)(clock*.7+i),TINT_WARD_CORE,.76);
                }
            }
            return;
        }
        boolean bind=p.variant()==3&&code!=HerbVisuals.RESTORATION;
        boolean fieldPulse=p.anchor()<0&&(p.variant()==6||p.variant()==7);
        double reach=r*(.61+b.progress*.38);
        int count=b.reduced?3:fieldPulse?8:5;
        for(int i=0;i<count;i++){
            double a=i*2.399963+.11;
            Vec3 tangent=new Vec3(-Math.sin(a),0,Math.cos(a));
            Vec3 rise=UP.add(Math.cos(a)*.27,0,Math.sin(a)*.27).normalize();
            Vec3 point=circle(at,reach*(.36+(i%3)*.21),a,.20+b.progress*(bind?.20:.70));
            b.frame(point,tangent,rise,.23+reach*.082,.32+reach*.07,
                    bind?HERB_HD_VINE:p.variant()==6?HERB_HD_SPROUT:HERB_HD_LEAF,(int)(clock*.75+i),.88);
        }
        if(fieldPulse)rim(b,at.add(0,.025,0),reach,HERB_HD_RIM,clock*.55,.85);
        chips(b,at,reach+.2,bind?.72:1.12,bind?HERB_HD_PETAL:HERB_HD_DEW,clock,6,.88);
        if(!b.reduced) chips(b,at,reach*.72,.75,HERB_HD_PETAL,clock*.69+1,4,.65);
    }

}
