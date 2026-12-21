package com.myriad.character.skills.hanze;

import com.myriad.character.ability.AbilityMeshBuilder;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.ability.FrostHerbModels;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.Vec3;

import java.util.List;

import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;
import static com.myriad.character.ability.FrostHerbLayers.*;

public final class IceVfxGeometry {
    /** Distinct angle markers carried on existing theme=6 payloads. */
    public static final int ANGLE_STACK_BASE = 200;
    public static final int ANGLE_ROOT_SHACKLE = 210;
    public static final int ANGLE_BRITTLE_CRACK = 211;
    public static final int ANGLE_FREEZE_SNAP_STACK = 212;
    public static final int ANGLE_FREEZE_DIRECT = 213;
    public static final int ANGLE_HEAVY_ICICLE = 220;

    private IceVfxGeometry() {}

    public static boolean usesSpikeModel(AbilityVfxPayload p) {
        return p.theme()==6&&p.kind()==PILLAR&&(p.variant()==4||p.variant()==6);
    }

    public static List<Quad> build(AbilityVfxPayload p, float age, boolean reduced) {
        if (IceBarrierVfxGeometry.handles(p)) return IceBarrierVfxGeometry.build(p, age, reduced);
        var b = new AbilityMeshBuilder(p,age,reduced,maxQuads(p));
        Vec3 at = p.from(), end = p.to(), forward = direction(at,end), side = side(forward);
        double clock = p.started()%240 + age;
        double r = p.kind()==TRAIL&&p.angle()==270?p.radius():Math.max(.25,p.radius());
        switch (p.kind()) {
            case FLIGHT -> {
                if (at.distanceToSqr(end) < 1e-8) break;
                Vec3 head = at.lerp(end,Math.clamp(age,0,1));
                boolean lance = p.variant()==5;
                boolean heavyIcicle = p.variant()==2 && Math.round(p.angle())==ANGLE_HEAVY_ICICLE;
                Vec3 normal = side.cross(forward);
                double rotation = clock*(lance?.17:heavyIcicle?.28:.41);
                Vec3 wing = side.scale(Math.cos(rotation)).add(normal.scale(Math.sin(rotation)));
                Vec3 up = wing.cross(forward);
                com.myriad.character.ability.FrostHerbModels.frost(b,head,forward,p.variant(),clock);
                double size=p.variant()==0?.71:lance?1.33:heavyIcicle?1.45:1;
                if (heavyIcicle) {
                    prism(b,head.subtract(forward.scale(.10)),forward,wing,up,1.18,.24);
                    b.frame(head.subtract(forward.scale(.12)),forward,wing,.52,.22,FROST_HD_PLATE,(int)(clock*.7),.92);
                    b.frame(head.subtract(forward.scale(.12)),forward,up,.52,.22,FROST_HD_SHIVER,(int)(clock*.7+1),.88);
                }
                Vec3 rear = head.subtract(forward.scale((lance?.75:heavyIcicle?.48:.31)*size));
                Vec3 tail = rear.subtract(forward.scale(.92*size));
                ribbon(b,tail,rear,wing,(heavyIcicle?.28:.20)*size,FROST_HD_STREAM,clock,.96);
                ribbon(b,tail.add(up.scale(.027)),rear.add(up.scale(.027)),up,(heavyIcicle?.34:.25)*size,FROST_HD_MIST,clock+2,.72);
                if(!reduced)b.frame(rear.subtract(forward.scale(.21)),forward,up,.55*size,(heavyIcicle?.30:.23)*size,FROST_HD_SHARD,(int)(clock*.8+2),.87);
            }
            case TRAIL, BEAM -> {
                Vec3 up = side.cross(forward);
                ribbon(b,at,end,side,r,FROST_HD_STREAM,clock,.72);
                ribbon(b,at.add(up.scale(.024)),end.add(up.scale(.024)),up,r*1.6,FROST_HD_MIST,clock*.66+2,.66);
                if (!b.reduced) b.frame(at.lerp(end,.56),forward,up,at.distanceTo(end)*.52,r*1.12,
                        FROST_HD_SHARD,(int)(clock*.81),.63);
            }
            case SEAL -> seal(b,p,at,r,clock);
            case SHIELD -> shield(b,p.variant(),at,r,clock);
            case PILLAR -> eruption(b,p,at,end,clock);
            case CHARGE -> {
                rim(b,at,r,FROST_HD_FISSURE,clock*.74,.88);
                b.frame(at.add(0,.25,0),X,UP,.32,.36,FROST_HD_PLATE,(int)(clock),.82);
                chips(b,at,r,.5,FROST_HD_SHARD,clock,4,.83);
            }
            case BURST -> impact(b,p,at,r,clock);
            case ARC -> {
                if (p.angle() > 0 && p.angle() < 180) {
                    sectorArc(b, p, at, end, r, clock);
                } else {
                    Vec3 brace = at.add(forward.scale(.33));
                    b.frame(brace,forward,UP,r*.71,r*.23,FROST_HD_SHIVER,(int)(clock),.91);
                    b.frame(brace.add(side.scale(.024)),forward,side,r*.77,r*.32,FROST_HD_STREAM,(int)(clock+1),.90);
                    chips(b,brace,r*.55,.60,FROST_HD_SHARD,clock,5,.93);
                }
            }
            // WALL and directional barrier bursts/warning are delegated to IceBarrierVfxGeometry above.
            default -> {
                rim(b,at,r,FROST_HD_RIM,clock,.85);
                chips(b,at,r,.49,FROST_HD_SHARD,clock,4,.9);
            }
        }
        return b.result();
    }

    private static void seal(AbilityMeshBuilder b, AbilityVfxPayload p, Vec3 at, double r, double clock) {
        if (Math.round(p.angle()) == ANGLE_ROOT_SHACKLE) {
            rootShackle(b, at, r, clock);
            return;
        }
        boolean warning = p.angle()==359;
        if (p.variant()==1) {
            chips(b,at,r*1.35,.55,FROST_HD_SHARD,clock,3,.71);
            b.frame(at.add(0,.031,0),X,Z,r,r,FROST_HD_PLATE,(int)(clock*.36),.68);
            return;
        }
        if (p.variant()==2) {
            rim(b,at,r,FROST_HD_FISSURE,clock*.82,.92);
            chips(b,at,r,.39,FROST_HD_SHARD,clock,4,.78);
            return;
        }
        double open = warning ? 1.0 : p.life()>25 ? Math.min(1,.8+b.progress*2.1) : .79+b.progress*.21;
        rim(b,at,r*open,FROST_HD_RIM,clock*.34,warning?.70:.94);
        if (p.variant()==6 || p.variant()==7 || warning) {
            double inset = p.variant()==6 ? .88 : .80;
            rim(b,at.add(0,.019,0),r*open*inset,FROST_HD_RIM,clock*.39+2,warning?.36:.47);
            if (!warning && p.variant()==7) {
                int count = b.reduced?4:7;
                for (int i=0;i<count;i++) {
                    double angle = i*Math.PI*2/count+.31;
                    Vec3 across = new Vec3(-Math.sin(angle),0,Math.cos(angle));
                    Vec3 foot = circle(at,r*(.55+.37*b.progress),angle,.27);
                    b.frame(foot,across,UP,.37+r*.032,.43,FROST_HD_PLATE,(int)(clock*.67+i),.82);
                }
            } else if (!warning && p.variant()==6) {
                chips(b,at,r*.94,.42,FROST_HD_SHARD,clock*.6,5,.69);
            }
        } else {
            rim(b,at.add(0,.028,0),r*.91,FROST_HD_FISSURE,clock*.52,.72);
        }
    }

    /** Ankle-level ice cuff strictly tied to real root (g1_root > 0); kept below y=0.35. */
    private static void rootShackle(AbilityMeshBuilder b, Vec3 at, double r, double clock) {
        double cuffR = Math.clamp(r, .40, .58);
        Vec3 floor = at.add(0, .06, 0);
        rim(b, floor, cuffR, FROST_HD_FISSURE, clock * .3, .95);
        int clamps = 4;
        for (int i = 0; i < clamps; i++) {
            double a = i * Math.PI * .5 + Math.PI * .25;
            Vec3 radial = new Vec3(Math.cos(a), 0, Math.sin(a));
            Vec3 tangent = new Vec3(-Math.sin(a), 0, Math.cos(a));
            Vec3 cuff = circle(at, cuffR * .92, a, .18);
            Vec3 tilt = UP.subtract(radial.scale(.28)).normalize();
            b.frame(cuff, tangent, tilt, .20, .14, FROST_HD_PLATE, (int)(clock * .4 + i), .94);
            b.frame(cuff.add(radial.scale(.03)), radial, UP, .13, .13, FROST_HD_SHARD, (int)(clock * .5 + i), .90);
        }
    }

    /** Horizontal fan sector anchored at `at` along horizontal heading toward `end` (e.g. E-B 60deg / 6b). */
    private static void sectorArc(AbilityMeshBuilder b, AbilityVfxPayload p, Vec3 at, Vec3 end, double r, double clock) {
        Vec3 flat = end.subtract(at).multiply(1, 0, 1);
        Vec3 heading = flat.lengthSqr() < 1e-8 ? Z : flat.normalize();
        double halfRad = Math.toRadians(p.angle() * 0.5);
        double baseYaw = Math.atan2(heading.z, heading.x);
        Vec3 leftDir = new Vec3(Math.cos(baseYaw - halfRad), 0, Math.sin(baseYaw - halfRad));
        Vec3 rightDir = new Vec3(Math.cos(baseYaw + halfRad), 0, Math.sin(baseYaw + halfRad));
        Vec3 ground = new Vec3(at.x, at.y, at.z);

        // Two crisp side edge beams defining the exact angular cone boundary.
        ribbon(b, ground, ground.add(leftDir.scale(r)), UP, .14, FROST_HD_RIM, clock, .95);
        ribbon(b, ground, ground.add(rightDir.scale(r)), UP, .14, FROST_HD_RIM, clock + 1, .95);

        int segs = b.reduced ? 5 : 8;
        double waveR = r * (0.30 + 0.68 * b.progress);
        for (int i = 0; i < segs; i++) {
            double a0 = baseYaw - halfRad + (2 * halfRad) * i / segs;
            double a1 = baseYaw - halfRad + (2 * halfRad) * (i + 1) / segs;
            Vec3 o0 = ground.add(Math.cos(a0) * r, 0, Math.sin(a0) * r);
            Vec3 o1 = ground.add(Math.cos(a1) * r, 0, Math.sin(a1) * r);
            ribbon(b, o0, o1, UP, .16, FROST_HD_FISSURE, clock + i, .92);
            Vec3 w0 = ground.add(Math.cos(a0) * waveR, .04, Math.sin(a0) * waveR);
            Vec3 w1 = ground.add(Math.cos(a1) * waveR, .04, Math.sin(a1) * waveR);
            ribbon(b, w0, w1, UP, .22, FROST_HD_STREAM, clock + i * .7, .88);
        }

        int rays = b.reduced ? 3 : 5;
        for (int i = 0; i < rays; i++) {
            double frac = rays == 1 ? .5 : i / (double)(rays - 1);
            double a = baseYaw - halfRad + (2 * halfRad) * frac;
            Vec3 dir = new Vec3(Math.cos(a), 0, Math.sin(a));
            double startD = r * (.14 + .22 * b.progress);
            double endD = r * (.55 + .43 * b.progress);
            ribbon(b, ground.add(dir.scale(startD)).add(0, .03, 0), ground.add(dir.scale(endD)).add(0, .03, 0),
                    UP, .13, FROST_HD_SHIVER, clock + i, .82);
            if (!b.reduced) {
                Vec3 shardPos = ground.add(dir.scale(r * (.35 + .52 * b.progress))).add(0, .18, 0);
                b.frame(shardPos, dir, UP, .32, .16, FROST_HD_SHARD, (int)(clock + i), .90);
            }
        }
    }

    /** Smooth curved protective frost shell for real shields (P-B v=1, W v=3, U-B v=7), kept below head/health bar. */
    private static void shield(AbilityMeshBuilder b, int variant, Vec3 at, double r, double clock) {
        double shellR = Math.max(.62, r + .18);
        double bandY = variant == 1 ? .68 : .76;
        rim(b, at.add(0, bandY, 0), shellR, FROST_HD_RIM, clock * .28, variant == 1 ? .62 : .74);
        int count = b.reduced ? 3 : variant == 7 ? 6 : 4;
        for (int i = 0; i < count; i++) {
            double a = i * 2 * Math.PI / count + clock * .038;
            Vec3 tangent = new Vec3(-Math.sin(a), 0, Math.cos(a));
            Vec3 outward = new Vec3(Math.cos(a), 0, Math.sin(a));
            double h = variant == 7 ? .52 : variant == 1 ? .36 : .46;
            double w = variant == 7 ? .34 : variant == 1 ? .26 : .30;
            double centerY = variant == 1 ? .82 : variant == 7 ? .90 : .86;
            Vec3 center = circle(at, shellR, a, centerY);
            b.frame(center, tangent, UP, w, h, FROST_HD_PLATE, (int)(clock * .35 + i), .86);
            b.frame(center.add(outward.scale(.028)), tangent, UP, w * .84, h * .76,
                    FROST_HD_MIST, (int)(clock * .5 + i), .54);
        }
    }

    private static void eruption(AbilityMeshBuilder b, AbilityVfxPayload p, Vec3 at, Vec3 end, double clock) {
        double h = Math.max(.6,at.distanceTo(end));
        if (usesSpikeModel(p)) {
            boolean expanse=p.variant()==6;
            Vec3 flat=end.subtract(at).multiply(1,0,1);
            Vec3 heading=flat.lengthSqr()<1E-8?Z:flat.normalize();
            h=Math.max(.6,end.y-at.y);
            FrostHerbModels.spikes(b,at,heading,h,expanse);
            rim(b,at,expanse?1.86:1.47,FROST_HD_FISSURE,clock*.66,.95);
            if(!b.reduced) {
                Vec3 lateral=side(heading);
                ribbon(b,at.add(lateral.scale(-1.25)).add(0,.19,0),
                        at.add(lateral.scale(1.25)).add(0,.22,0),UP,.38,FROST_HD_MIST,clock,.75);
            }
        } else if (p.variant()==0) {
            b.frame(at.add(0,.079,0),X,Z,.82,.82,FROST_HD_FISSURE,(int)(clock),.90);
            b.frame(at.add(0,.44,0),X,UP,.47,.54,FROST_HD_PLATE,(int)(clock),.94);
            b.frame(at.add(0,.50,0),Z,UP,.52,.52,FROST_HD_SHIVER,(int)(clock+2),.93);
        } else {
            rim(b,at,Math.min(1.4,h*.36),FROST_HD_FISSURE,clock*.66,.95);
            int columns = b.reduced ? 2 : 4;
            for (int i=0;i<columns;i++) {
                double a = i*2.399963;
                double scale = i==0 ? 1 : .65+(i%2)*.13;
                Vec3 position = circle(at,i*.22,a,h*.36*scale);
                Vec3 lean = new Vec3(.21*Math.cos(a),1,.21*Math.sin(a)).normalize();
                Vec3 right = side(lean);
                prism(b,position,lean,right,right.cross(lean),h*.81*scale,.22*scale);
                b.frame(position,right,lean,.25*scale,h*.43*scale,FROST_HD_SHIVER,(int)(clock+i),.84);
            }
        }
        chips(b,at,.42+b.progress*.72,h*.83,FROST_HD_SHARD,clock,9,.86);
    }

    private static void impact(AbilityMeshBuilder b, AbilityVfxPayload p, Vec3 at, double r, double clock) {
        int code = Math.round(p.angle());
        if (code == ANGLE_BRITTLE_CRACK) {
            // Jagged diagonal torso fracture lines (y=0.58..1.34), distinctly open vs smooth protective shield shells.
            int cracks = b.reduced ? 3 : 4;
            for (int i = 0; i < cracks; i++) {
                double a = i * (2 * Math.PI / cracks) + .45 + clock * .02;
                Vec3 tangent = new Vec3(-Math.sin(a), 0, Math.cos(a));
                Vec3 radial = new Vec3(Math.cos(a), 0, Math.sin(a));
                Vec3 tilt = UP.scale(.78).add(tangent.scale(i % 2 == 0 ? .62 : -.62)).normalize();
                Vec3 pos = circle(at, .42, a, .84 + (i % 2) * .20);
                b.frame(pos, tilt, radial, .34, .11, FROST_HD_FISSURE, (int)(clock * .6 + i), .96);
                b.frame(pos.add(radial.scale(.035)), tilt, tangent, .18, .08, FROST_HD_SHARD, (int)(clock * .7 + i), .90);
            }
            return;
        }
        if (code == ANGLE_FREEZE_SNAP_STACK) {
            double snapR = Math.max(.28, r * (1.25 - .55 * b.progress));
            rim(b, at.add(0, .72, 0), snapR, FROST_HD_SHIVER, clock * .9, .92);
            chips(b, at.add(0, .35, 0), snapR, .95, FROST_HD_SHARD, clock, 4, .88);
            return;
        }
        if (code == ANGLE_FREEZE_DIRECT) {
            // Direct freeze flash (E-A / U-B): crisp radial ground burst + slim frost core, distinct from 3-stack snap.
            double spread = r * (.52 + .60 * b.progress);
            rim(b, at.add(0, .09, 0), spread, FROST_HD_RIM, clock * .6, .95);
            rim(b, at.add(0, .14, 0), spread * .72, FROST_HD_FISSURE, clock * .8, .92);
            b.frame(at.add(0, .82, 0), X, UP, .18, .66, FROST_HD_STREAM, (int)(clock), .92);
            b.frame(at.add(0, .82, 0), Z, UP, .18, .66, FROST_HD_SHIVER, (int)(clock + 1), .88);
            return;
        }
        double reach = r*(.68+.24*b.progress);
        if (p.variant()==4 || p.variant()==7) {
            rim(b,at,reach,FROST_HD_FISSURE,clock*.93,.91);
            rim(b,at.add(0,.024,0),reach*1.08,FROST_HD_RIM,clock,.87);
        } else if (code>=ANGLE_STACK_BASE+1&&code<=ANGLE_STACK_BASE+3) {
            int count = code-ANGLE_STACK_BASE;
            for (int i=0;i<count;i++) {
                double a = i * (Math.PI * 2 / count) + clock * .12;
                Vec3 point = circle(at, .36, a, .66);
                Vec3 tangent = new Vec3(-Math.sin(a), 0, Math.cos(a));
                b.frame(point,tangent,UP,.12,.17,FROST_HD_SHARD,(int)(clock+i),.90);
            }
            return;
        } else {
            b.frame(at.add(0,.19,0),X,UP,.40+reach*.44,.27+reach*.26,FROST_HD_SHIVER,(int)(clock),.91);
        }
        chips(b,at,reach, p.variant()==4?1.77:.82,FROST_HD_SHARD,clock,5,.81);
    }

    /** Decorative prisms belong to the existing ground impacts, never the flight body. */
    private static void prism(AbilityMeshBuilder b, Vec3 center, Vec3 along, Vec3 right, Vec3 up, double length, double w) {
        Vec3 nose = center.add(along.scale(length*.58));
        Vec3 back = center.subtract(along.scale(length*.48));
        Vec3 shoulder = center.add(along.scale(length*.11));
        Vec3 heel = center.subtract(along.scale(length*.26));
        Vec3[] axes = {right,up,right.scale(-1),up.scale(-1)};
        for (int i=0;i<4;i++) {
            Vec3 a = shoulder.add(axes[i].scale(w)), c = shoulder.add(axes[(i+1)%4].scale(w));
            Vec3 d = heel.add(axes[i].scale(w*.68)), e = heel.add(axes[(i+1)%4].scale(w*.68));
            b.atlasTriangle(nose,a,c,FROST_HD_MODEL,i);
            b.atlasTriangle(a,d,c,FROST_HD_MODEL,(i+1)%4);
            b.atlasTriangle(c,d,e,FROST_HD_MODEL,(i+1)%4);
            b.atlasTriangle(d,back,e,FROST_HD_MODEL,(i+2)%4);
        }
    }

}
