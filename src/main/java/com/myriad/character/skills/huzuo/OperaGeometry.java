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

/** Embroidered lines for Hu Zuo, crossing knife cuts for Hu Wei. Only real hit areas get a boundary. */
public final class OperaGeometry {
    private static final RosterProjectileModels MODELS = RosterProjectileModels.load("opera_mesh.json");
    private static final double DART_LENGTH = .51;
    private static final int ROPE_TRAIL = 359;
    private static final int RED=0xFF4328, JADE=0x39E6CC, GOLD=0xFFCB58, IVORY=0xFFF4D1;
    private final AbilityMeshBuilder mesh;
    private final AbilityVfxPayload p;
    private final Vec3 a, b, f, side, up, camera;
    private final double r, t, clock;
    private final int cell, step;
    private final boolean low;

    private OperaGeometry(AbilityVfxPayload recipe, float age, boolean reduced, Vec3 camera) {
        this.camera = camera;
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
        return forView(p,age,reduced,null);
    }

    public static boolean needsView(AbilityVfxPayload p) {
        if (p.theme()!=AbilityVfxPayload.HUZUO_THEME || p.personal()) return false;
        if (p.kind()==SEAL) return p.variant()==6 || p.angle()==OperaCues.STAGE;
        return p.kind()==BURST && (p.angle()==OperaCues.SILENCE || p.angle()==OperaCues.THREAD_LOCK);
    }

    public static List<Quad> forView(AbilityVfxPayload p, float age, boolean reduced, Vec3 camera) {
        if (!p.valid() || age<0 || age>=p.life()) return List.of();
        var g = new OperaGeometry(p, age, reduced, camera);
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
                if (p.variant()==0) {
                    // A short renewable lease, with progress supplied by the server even in slow time.
                    double u=p.angle()/99;
                    mesh.ring(a.add(0,.06,0),.70-.29*u,.042,GOLD,.86);
                    for (int sign:new int[]{-1,1}) {
                        Vec3 end=a.add(side.scale(.38*sign)).add(0,.45+.86*u,0);
                        silk(a.add(side.scale(.67*sign)).add(0,.12,0),end,side,.106,sign>0?RED:JADE,.9);
                    }
                    break;
                }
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
                if (p.angle()>=2) {
                    double u=(p.angle()-2)/99;
                    mesh.ring(a.add(0,.06,0),.52+.45*(1-u),.054,GOLD,.95);
                }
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
            case SEAL -> {
                if (p.angle()==OperaCues.LAND) landing();
                else if (p.angle()==OperaCues.HUSH) hush();
                else stage();
            }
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
        if (p.angle()==OperaCues.TRIP_LINE) {
            // Mark both edges of the trip test. The raised central strand is the actual dash path.
            mesh.rod(a,b,.041,IVORY,RED,0x8E1420,.97);
            for (int sign:new int[]{-1,1}) {
                var offset=side.scale(sign*TwinRules.LINE_WIDTH).add(0,-.07,0);
                mesh.line(a.add(offset),b.add(offset),UP,.036,RED,.68);
                var foot=sign<0 ? a : b;
                silk(foot,foot.add(0,.45,0),side,.135,RED,.94);
                mesh.frame(foot.add(0,.31,0),side,UP,.16,.16,OPERA_FOLDS,cell,GOLD,.93);
            }
            if (!low) {
                double u=Math.abs((clock%32)/16-1);
                var knot=a.lerp(b,u);
                silk(knot.subtract(f.scale(.22)),knot.add(f.scale(.22)),UP,.1,GOLD,.96);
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

    // W is a single low paper fan. Keep the true radius visible as the fragments spread.
    private void landing() {
        double wave=1-Math.pow(1-t,3);
        mesh.ring(a,r,.052,IVORY,.90);
        mesh.ring(a.add(0,.025,0),r*(.22+.76*wave),.14*(1-t)+.04,GOLD,.94);
        int count=low ? 6 : 14;
        for (int i=0;i<count;i++) {
            double angle=2*Math.PI*i/count;
            var radial=circle(Vec3.ZERO,1,angle,0);
            var tangent=side(radial);
            var tip=circle(a,(r-.22)*(.38+.62*wave),angle,.06+(low?0:(.28+.11*(i%3))*Math.sin(Math.PI*t)));
            silk(tip.subtract(radial.scale(.55*(1-t))),tip,tangent,.14,i%2==0?RED:GOLD,.87);
            mesh.frame(tip,tangent,UP,.19,.16,OPERA_FOLDS,step,IVORY,.94);
        }
    }

    // E2 closes inward in two halves. The silhouette never identifies a disguised actor.
    private void hush() {
        mesh.ring(a,r,.055,JADE,.94);
        double width=r*(1-.82*t);
        for (int sign:new int[]{-1,1}) {
            var center=a.add(side.scale(sign*width));
            var tip=center.add(0,.21+.46*(1-t),0);
            silk(center,tip,f,.22,JADE,.9);
            if (!low) {
                for (int i=-3;i<=3;i++) {
                    var tab=circle(a,width,Math.atan2(side.z,side.x)+(sign<0?Math.PI:0)+i*.35,.08);
                    silk(tab,tab.add(0,.28+.2*(1-t),0),side(tab.subtract(a)),.12,IVORY,.76);
                }
            }
        }
    }

    private void stage() {
        boolean opening = p.variant()==6;
        // Keep the gameplay boundary fixed while the inner trim closes on the second beat.
        mesh.ring(a,r,.055,opening ? RED : JADE,.97);
        trim(a,r,.94);
        // The four-block rim never moves. Red stitches travel inwards for the second beat.
        if (!opening) {
            double inset=r*(.95-.72*t*t);
            mesh.ring(a.add(0,.04,0),inset,.045+.055*t,RED,.96);
            for (int i=0;i<6;i++) {
                double angle=Math.PI*(.25+i/3.0);
                var end=circle(a,inset,angle,.10);
                silk(circle(a,r,angle,.085),end,UP,.075,RED,.94);
                if (!low) mesh.frame(end,X,Z,.18,.18,OPERA_FOLDS,step,GOLD,.97);
            }
        }
        int n = opening ? 4 : 6;
        for (int i=0; i<n; i++) {
            double angle = Math.PI*(.25+2.0*i/n);
            double radius = opening ? r : r*.95;
            Vec3 foot = circle(a,radius,angle,0);
            Vec3 tangent = new Vec3(-Math.sin(angle),0,Math.cos(angle));
            // Keep the upper decoration out of the camera without ever hiding the rim.
            boolean close=camera!=null && foot.distanceToSqr(camera)<6.25;
            Vec3 top = foot.add(0,close ? .33 : opening ? 2.02 : .62+.59*(1-t),0);
            int color = i%2==0 ? RED : JADE;
            silk(foot,top,tangent,opening ? .145 : .24,color,.9);
            if (opening) mesh.line(foot,top,tangent,.029,GOLD,.95);
            if (!low && !close) {
                Vec3 fringe = top.add(tangent.scale(.28)).add(0,-.49,0);
                silk(top,fringe,UP,.12,GOLD,.86);
                face(top,tangent,i%2==1,opening ? .15 : .115,.87);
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

    private void bind(boolean stage) {
        int strands=stage ? 3 : 2;
        for (int i=0;i<strands;i++) {
            double start=i*2*Math.PI/strands;
            Vec3 prev=circle(a,.55,start,.07);
            for (int j=1;j<=8;j++) {
                double u=j/8.0;
                Vec3 next=circle(a,.55-.23*u,start+u*Math.PI*1.55,.07+u*(.18+.52*Math.sin(t*Math.PI)));
                silk(prev,next,UP,.078,i%2==0?RED:GOLD,.96);
                prev=next;
            }
            if (!low) mesh.frame(prev,side,UP,.125,.14,OPERA_FOLDS,step,IVORY,.94);
        }
    }

    // Only the victim's small status symbols turn toward an observer. Never rotate the actual attack.
    private Vec3 shoulderAxis() {
        return camera==null || camera.subtract(a).horizontalDistanceSqr()<.04 ? side : side(direction(camera,a));
    }

    private void impact() {
        int cue = (int)p.angle();
        boolean wei = OperaCues.wei(cue);
        int color = wei ? JADE : RED;
        Vec3 center = a.add(0,.83,0);
        if (cue==OperaCues.PIERCE) {
            for (int sign:new int[]{-1,1}) {
                var tip=center.add(side.scale(sign*(.28+.43*t))).add(0,.25*t,0);
                silk(center,tip,UP,.075,GOLD,.92);
                if (!low) flakes(tip,.13,RED);
            }
        } else if (cue==OperaCues.THREAD_LOCK) {
            // The only recast target carries a gold running knot just above its feet.
            mesh.ring(a.add(0,.08,0),.54,.052,GOLD,.99);
            var across=shoulderAxis();
            for (int sign:new int[]{-1,1}) {
                var post=a.add(across.scale(sign*.50));
                var knot=post.add(0,.86+(low?0:.05*Math.sin(clock*.42)),0);
                silk(post.add(0,.08,0),knot,across,.075,RED,.97);
                var left=knot.subtract(across.scale(.088));
                var right=knot.add(across.scale(.088));
                mesh.quad(left,knot.add(0,-.14,0),right,knot.add(0,.14,0),GOLD,.98,0);
                mesh.frame(knot,across,UP,.17,.17,OPERA_FOLDS,cell,IVORY,1);
            }
        } else if (cue==OperaCues.TRIP || cue==OperaCues.BIND) {
            bind(cue==OperaCues.BIND);
        } else if (cue==OperaCues.SILENCE) {
            Vec3 across=shoulderAxis();
            Vec3 normal=UP.cross(across);
            Vec3 mark=a.add(across.scale(.68)).add(0,1.48,0);
            face(mark,across,true,.29,.98);
            Vec3 mouth=mark.add(0,-.085,0).subtract(normal.scale(.022));
            for (int sign:new int[]{-1,1}) {
                Vec3 edge=mouth.add(across.scale(.232*sign));
                mesh.line(edge,edge.lerp(mouth,Math.min(1,t*3.5)),normal,.068,RED,1);
            }
        } else if (cue==OperaCues.STUN) {
            var crown=a.add(0,2.03,0);
            mesh.ring(crown,.44,.048,GOLD,.97);
            for (int i=0;i<4;i++) {
                var spark=circle(crown,.43,i*Math.PI/2+(low?0:t*1.7),.055);
                mesh.frame(spark,side,UP,.16,.15,OPERA_FOLDS,step,IVORY,.99);
            }
        } else if (cue==OperaCues.CLOSE) {
            // Only a resolved second beat emits this accent. Roots get their own target signal.
            for (int i=0;i<6;i++) {
                double angle=Math.PI*(.25+i/3.0);
                silk(circle(a,r*.23*(1-t),angle,.10),a.add(0,.16+.52*t,0),UP,.10,RED,.94);
            }
            flakes(a.add(0,.37,0),.46,GOLD);
        } else if (cue==OperaCues.ARRIVE) {
            for (int sign:new int[]{-1,1}) {
                var hem=a.add(side.scale(sign*.32)).add(0,.12,0);
                silk(hem,hem.add(side.scale(sign*(.22+.42*t))).add(0,1.1*(1-t),0),side,.13,
                        sign==1 ? RED : JADE,.94);
            }
        } else if (cue==OperaCues.MARK_RED || cue==OperaCues.MARK_JADE) {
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
