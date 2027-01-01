package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.AbilityMeshBuilder;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.ability.RosterProjectileModels;
import com.myriad.network.payload.AbilityVfxPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Embroidered lines for Hu Zuo, crossing knife cuts for Hu Wei. Only the stage is an area warning. */
public final class OperaGeometry {
    private static final RosterProjectileModels MODELS = RosterProjectileModels.load("opera_mesh.json");
    private static final double DART_LENGTH = .51;
    private static final int ROPE_TRAIL = 359;
    private static final int RED=0xFF4328, JADE=0x39E6CC, GOLD=0xFFCB58, IVORY=0xFFF4D1;
    private final AbilityMeshBuilder mesh;
    private final AbilityVfxPayload p;
    private final Vec3 a, b, f, side, up;
    private final double r, t, clock;
    private final int cell, step;
    private final boolean low;

    private OperaGeometry(AbilityVfxPayload recipe, float age, boolean reduced) {
        p = recipe;
        low = reduced;
        mesh = new AbilityMeshBuilder(p, age, low, low ? 96 : 212);
        a = p.from();
        b = p.to();
        f = direction(a,b);
        side = side(f);
        up = side.cross(f).normalize();
        r = p.radius();
        t = mesh.progress;
        clock = mesh.clock;
        cell = low ? 0 : (int)(Math.floor(clock/2) % 4);
        step = Math.min(3, (int)(t*4));
    }

    public static List<Quad> build(AbilityVfxPayload p, float age, boolean reduced) {
        var g = new OperaGeometry(p, age, reduced);
        return g.compose(age);
    }

    // Basic darts use the same skill slot, but only the Q projectile has a flight instance.
    public static boolean ropeDart(AbilityVfxPayload p) {
        return p.theme()==AbilityVfxPayload.HUZUO_THEME && p.variant()==2 && p.kind()==FLIGHT && p.instance()>0;
    }

    public static boolean ropeSegment(AbilityVfxPayload p) {
        return p.theme()==AbilityVfxPayload.HUZUO_THEME && p.variant()==2 && p.kind()==TRAIL && p.angle()==ROPE_TRAIL;
    }

    /** Keep the authorized segment after the next sample replaces the moving dart. */
    public static AbilityVfxPayload ropeTrail(AbilityVfxPayload flight, Vec3 localEye, boolean leftHand) {
        if (!ropeDart(flight) || flight.from().distanceToSqr(flight.to())<1e-8) return null;
        Vec3 start = flight.from();
        // Offset the near end towards the throwing hand so it does not cover the crosshair.
        if (localEye!=null && start.distanceToSqr(localEye)<.81) {
            Vec3 forward = direction(start,flight.to());
            Vec3 right = side(forward);
            start = start.add(right.scale(leftHand ? -.31 : .31)).subtract(right.cross(forward).scale(.32));
        }
        return new AbilityVfxPayload(flight.owner(),-1,flight.theme(),flight.variant(),TRAIL,
                start,flight.to(),.021f,ROPE_TRAIL,8,flight.started(),flight.personal());
    }

    private List<Quad> compose(float age) {
        switch (p.kind()) {
            case FLIGHT -> {
                Vec3 tip = a.lerp(b,Math.min(1,age));
                int color = p.angle()==180 ? GOLD : RED;
                Vec3 tail = a.subtract(f.scale(p.instance()>0 ? .56 : .28));
                silk(tail,tip,side,r*.92,color,.94);
                if (!low) silk(tail.add(up.scale(.055)),tip,up,r*.72,GOLD,.88);
                if (age<1) {
                    var body = new ArrayList<Quad>();
                    MODELS.append(body,"red_thread",tip,f,ropeDart(p) ? 2*DART_LENGTH : DART_LENGTH,OPERA_STEEL,1);
                    body.addAll(mesh.result());
                    return body;
                }
            }
            case BEAM, WALL -> thread();
            case TRAIL -> {
                if (ropeSegment(p)) {
                    Vec3 end = a.lerp(b,Math.min(1,age));
                    mesh.rod(a,end,r,0xFF8960,RED,0x9D1422,.96);
                    if (!low) {
                        silk(a,end,up,r*1.65,RED,.78);
                        mesh.rod(a.lerp(end,.46),a.lerp(end,.51),r*1.22,IVORY,GOLD,0xC65D25,1);
                    }
                    break;
                }
                // Each sample covers only the actual swept step. Do not predict through a wall.
                boolean rope = p.variant()==4;
                int color = rope ? RED : JADE;
                double span = .22*(1-t);
                silk(a,b,up,span,color,.86);
                if (!low) {
                    Vec3 offset = side.scale(.19);
                    silk(a.add(offset),b.add(offset),side,span*.65,rope ? GOLD : IVORY,.76);
                    flakes(a.lerp(b,.6),.19+t*.16,color);
                }
            }
            case CHARGE -> {
                boolean wei = p.angle()>=100;
                double progress = (p.angle() % 100)/99;
                Vec3 source = a.add(0,.84,0);
                for (int sign : new int[]{-1,1}) {
                    Vec3 wing = source.add(side.scale(sign*(.56-.27*progress)));
                    silk(wing,source.add(f.scale(1.15)).add(side.scale(sign*.14)),up,.15,
                            wei ? JADE : RED,.84);
                }
            }
            case ARC -> slash();
            case PILLAR -> {
                var body = new ArrayList<Quad>();
                boolean wei = p.angle()==1;
                double bob = low ? 0 : .075*Math.sin(clock*.19);
                Vec3 top = b.add(0,bob,0);
                MODELS.appendOriented(body,wei ? "opera_wei_mask" : "opera_zuo_mask",top,UP,
                        X.yRot((float)(low ? 0 : clock*.047 % (Math.PI*2))),1.42,OPERA_SILK,.98f);
                trim(a,.67,.88);
                silk(a,top,X,.11,wei ? JADE : RED,.82);
                if (!low) silk(a,top,Z,.075,GOLD,.75);
                body.addAll(mesh.result());
                return body;
            }
            case SEAL -> stage();
            case BURST, SHIELD -> impact();
            default -> { }
        }
        return mesh.result();
    }

    private void silk(Vec3 from, Vec3 to, Vec3 axis, double width, int tint, double alpha) {
        double length = from.distanceTo(to);
        if (length<.01 || width<.002) return;
        mesh.frame(from.lerp(to,.5),direction(from,to),axis,length*.5,width,OPERA_BROCADE,cell,tint,alpha);
    }

    private void thread() {
        if (p.personal()) {
            // Long navigation tethers are private. Travel does not restart at every renewal.
            mesh.line(a,b,UP,r*.55,p.variant()==0 ? RED : GOLD,.74);
            if (!low) {
                double u = (clock%32)/32;
                silk(a.lerp(b,u*.93),a.lerp(b,u*.93+.07),up,.054,IVORY,.92);
            }
            return;
        }
        boolean pull = p.angle()==OperaCues.PULL;
        Vec3 end = pull ? b.lerp(a,.55*t) : b;
        mesh.line(a,end,side,Math.max(.025,r*.5),RED,.91);
        silk(a,end,up,r*1.4,RED,.92);
        if (!low) {
            double u = pull ? 1-t : p.variant()==4 ? (clock%16)/16 : t;
            Vec3 knot = a.lerp(b,u);
            silk(knot.subtract(f.scale(.22)),knot.add(f.scale(.22)),side,.09,GOLD,.95);
            mesh.frame(knot,side,up,.13,.13,OPERA_FOLDS,cell,GOLD,.86);
        }
    }

    private void slash() {
        // Single-target knife contact. Confine both diagonal cuts to the confirmed endpoint.
        boolean third = p.angle()>100;
        double head = Math.min(1,t*3.4);
        for (int i=0; i<(third?2:1); i++) {
            double sweep = i==0 ? head : Math.clamp((t-.18)*3.4,0,1);
            Vec3 axis = side.scale(i==0 ? .58 : -.58).add(up.scale(.82));
            Vec3 center = b.subtract(f.scale(.12+i*.08));
            Vec3 from = center.subtract(axis.scale(.72));
            Vec3 to = from.add(axis.scale(sweep*1.44));
            Vec3 edge = axis.cross(f).normalize();
            silk(from,to,edge,.25,i==0 ? JADE : GOLD,.96);
            silk(from,to,f,.32,i==0 ? JADE : RED,.90);
            mesh.line(from,to,f,.026,IVORY,.96);
            if (!low) flakes(to,.26,i==0 ? JADE : RED);
        }
    }

    private void trim(Vec3 at, double radius, double opacity) {
        // Outer gold stitches end just inside the exact server boundary.
        mesh.frame(at.add(0,.018,0),X,Z,radius*1.055,radius*1.055,OPERA_STAGE,cell,opacity);
    }

    private void stage() {
        boolean opening = p.variant()==6;
        // Keep the gameplay boundary fixed while the inner trim closes on the second beat.
        mesh.ring(a,r,.055,opening ? RED : JADE,.97);
        trim(a,r,.94);
        if (!opening && !low) trim(a,r*(.38+.62*t),.77);
        int n = opening ? 4 : 6;
        for (int i=0; i<n; i++) {
            double angle = Math.PI*(.25+2.0*i/n);
            double radius = opening ? r : r*(.28+.57*t);
            Vec3 foot = circle(a,radius,angle,0);
            Vec3 tangent = new Vec3(-Math.sin(angle),0,Math.cos(angle));
            Vec3 top = foot.add(0,opening ? 2.28 : .5+1.45*t,0);
            int color = i%2==0 ? RED : JADE;
            silk(foot,top,tangent,opening ? .145 : .24,color,.9);
            if (opening) mesh.line(foot,top,tangent,.029,GOLD,.95);
            if (!low) {
                Vec3 fringe = top.add(tangent.scale(.28)).add(0,-.49,0);
                silk(top,fringe,UP,.12,GOLD,.86);
                face(top,tangent,i%2==1,.19,.91);
            }
        }
    }

    private void face(Vec3 point, Vec3 across, boolean wei, double size, double alpha) {
        mesh.frame(point,across,UP,size,size,OPERA_FACES,(wei?1:0)+(t>.62&&!low ? 2 : 0),alpha);
    }

    private void flakes(Vec3 point, double size, int color) {
        mesh.frame(point,side,up,size,size,OPERA_FOLDS,step,color,.94);
        if (!low) mesh.frame(point,f,up,size*.72,size*.88,OPERA_FOLDS,step,GOLD,.78);
    }

    private void impact() {
        int cue = (int)p.angle();
        boolean wei = OperaCues.wei(cue);
        int color = wei ? JADE : RED;
        Vec3 center = a.add(0,.83,0);
        if (cue==OperaCues.MARK_RED || cue==OperaCues.MARK_JADE) {
            // Place the mask beyond the shoulder silhouette, including bulky held items.
            Vec3 cheek = center.add(side.scale(.65)).subtract(f.scale(.22)).add(0,.38+.16*t,0);
            face(cheek,side,wei,.225,.98);
            if (!low) silk(cheek.add(0,-.43,0),cheek,side,.094,color,.88);
        } else if (cue==OperaCues.DUET || cue==OperaCues.FINALE) {
            // The handoff dash may end just one block away. Keep the masks at the
            // shoulders and cross the threads, leaving the target's head uncovered.
            center = a.add(0,1.22,0).subtract(f.scale(.16));
            double offset = .46 + (low ? 0 : .44*Math.max(0,1-2*t));
            for (int sign : new int[]{-1,1}) {
                Vec3 tip = center.add(side.scale(sign*offset)).add(0,sign*.075,0);
                face(tip,side,sign>0,.19,.98);
                Vec3 knot = center.subtract(f.scale(.18)).add(0,-.11,0);
                silk(tip,knot,UP,.075,sign>0 ? JADE : RED,.93);
            }
            if (t>.23) flakes(center.subtract(f.scale(.18)),(cue==OperaCues.FINALE ? 1.18 : .77)*t,GOLD);
            trim(a,.38+.54*t,.8);
        } else if (OperaCues.costume(cue)) {
            if (cue==OperaCues.SHATTER) {
                flakes(center,.65+.64*t,IVORY);
                return;
            }
            double open = cue==OperaCues.VEIL ? 1-t : t;
            double angle = Math.atan2(f.z,f.x) + (low ? 0 : open*2.75);
            for (int sign : new int[]{-1,1}) {
                Vec3 wing = circle(a,sign*(.32+open*.42),angle,.26+.79*open);
                Vec3 tangent = new Vec3(-Math.sin(angle),0,Math.cos(angle));
                silk(wing.add(0,-.52,0),wing.add(tangent.scale(sign*.41)).add(0,.66,0),
                        tangent,.29,sign==1 ? color : GOLD,.9);
                if (!low) flakes(wing,.28+.45*t,color);
            }
            if (cue==OperaCues.SWAP_RED || cue==OperaCues.SWAP_JADE)
                face(center.add(side.scale(.54)).add(0,.33*t,0),side,wei,.29,.96);
        } else {
            if (p.angle()==1) { flakes(a,.29,GOLD); return; }
            if (cue==OperaCues.DART || cue==OperaCues.CUT) center = center.subtract(f.scale(.44));
            double size = Math.min(.84,r)*(.44+.6*t);
            flakes(center,size,color);
            silk(center.subtract(side.scale(size)),center.add(side.scale(size)),up,.13,IVORY,.98);
            if (!low) silk(center.subtract(up.scale(size)),center.add(up.scale(size)),side,.08,GOLD,.86);
        }
    }
}
