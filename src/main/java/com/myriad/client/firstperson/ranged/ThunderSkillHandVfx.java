package com.myriad.client.firstperson.ranged;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.tianxing.ThunderLayers;
import static com.myriad.character.skills.tianxing.ThunderLayers.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.joml.Matrix4f;
import static com.myriad.character.skills.tianxing.ThunderSwordKinematics.TIP;
import java.util.*;

import static com.myriad.network.payload.ThunderSkillViewPayload.*;

/** View-space discharges and grip-local arcs share the sampled sword pose. */
public final class ThunderSkillHandVfx {
    private ThunderSkillHandVfx() {}

    public static List<Quad> camera(ThunderSkillMotion.Frame f, double tick, boolean left) {
        return camera(f,tick,left,ThunderSkillRig.sword(f,left),false);
    }

    public static List<Quad> camera(ThunderSkillMotion.Frame f, double tick, boolean left, Matrix4f sword, boolean reduced) {
        if (reduced) tick = 0;
        int action = f.action();
        if (action < 0) return List.of();
        var out = new ArrayList<Quad>();
        var layers = new ThunderLayers(out,tick,1,48);
        double t = f.progress();
        int hand = left ? -1 : 1;
        if (action == GROUND || action == ARC_READY || action == ARC_FIRE || action == SLASH_READY) {
            var point = sword.transformPosition(new Vector3f(0,TIP,0));
            Vec3 tip = new Vec3(point.x,point.y,point.z);
            if (action != GROUND) {
                double power = action == ARC_FIRE ? 1-t : .45+.5*t;
                double size = reduced ? .08 : .16-.07*t;
                layers.sheet(tip,X.scale(size),UP.scale(size),THUNDER_PIXEL_CORONA,ICE,power,0);
                return List.copyOf(out);
            }
            float fade = (float)(1 - t * 14 / 4);
            if (fade <= 0) return List.of();
            Vec3 end = new Vec3(0,-1.62,tip.z-1.8);
            Vec3 axis = end.subtract(tip).normalize();
            Vec3 side = side(axis);
            if (!reduced) {
                layers.span(tip,end,side.scale(.094),THUNDER_PIXEL_BOLT,ICE,fade,0);
                layers.span(tip,end,axis.cross(side).scale(.138),THUNDER_PIXEL_BOLT,CYAN,fade*.86,2);
            }
            layers.sheet(tip,X.scale(.105),UP.scale(.105),THUNDER_PIXEL_CORONA,ICE,fade,1);
        } else if (action == ThunderSkillMotion.AIM
                || action == NINE_FIRE || action == GUARD || action == JUDGMENT_READY) {
            var palm = ThunderSkillRig.main(f,left).transformPosition(new Vector3f(0,.12f,-.06f));
            Vec3 center = new Vec3(palm.x,palm.y,palm.z);
            double power = switch (action) {
                case GUARD -> Math.sin(Math.PI*t);
                case NINE_FIRE -> 1-t;
                case JUDGMENT_READY -> .82;
                default -> .42 + .54*t;
            };
            if (power < .005) return List.of();
            double radius = (action == GUARD ? .17 : action == JUDGMENT_READY ? .084 : .12) * power;
            int strokes = action == GUARD ? 3 : 2;
            for (int i=0; i<strokes; i++) {
                double angle = hand*(tick*(i%2==0 ? .28 : -.19) + i*2.4);
                Vec3 right = new Vec3(Math.cos(angle),Math.sin(angle),0);
                Vec3 up = new Vec3(-Math.sin(angle),Math.cos(angle),.31*(i-1));
                Vec3 at = center.add(0,0,-.025*i);
                layers.sheet(at,right.scale(radius*1.48),up.scale(radius*1.65),
                        THUNDER_PIXEL_SLASH,i==0 ? ICE : CYAN,power,i*3);
            }
            layers.sheet(center,X.scale(radius),UP.scale(radius),THUNDER_PIXEL_CORONA,ICE,power,0);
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

    public static List<Quad> blade(ThunderSkillMotion.Frame f, double tick) {
        if (f.action()!=SLASH_READY && f.action()!=SLASH_FIRE && f.action()!=JUDGMENT_READY
                && f.action()!=JUDGMENT_FIRE) return List.of();
        double top = f.action()==JUDGMENT_READY ? ThunderSkillRig.wipeHeight(f.progress()) : 1.38;
        return winding(tick, top, .52 + .43 * (ThunderSkillMotion.ready(f.action()) ? f.progress() : 1-f.progress()));
    }

    /** Two continuously mapped ribbons spiral in and out of the sword's depth plane. */
    public static List<Quad> winding(double tick, double top, double alpha) {
        var out = new ArrayList<Quad>();
        var layers = new ThunderLayers(out,tick,1,48);
        for (int band=0; band<2; band++) {
            Vec3 previous=null, width=null;
            for (int i=0; i<=10; i++) {
                double t=i/10.0;
                double a=tick*.26+band*2.88+t*8.8;
                double radius=(.076+.026*Math.sin(t*18+tick*.28))*(1-band*.21);
                Vec3 radial=new Vec3(Math.cos(a),0,Math.sin(a));
                Vec3 point=radial.scale(radius).add(0,.16+(top-.16)*t,0);
                Vec3 edge=radial.scale(.07).add(0,.035,0);
                if (i>0) layers.strip(previous,point,width,edge,(i-1)/10.0,t,
                        band==0 ? THUNDER_PIXEL_BOLT : THUNDER_PIXEL_SEAL,
                        band==0 ? ICE : CYAN,band==0 ? alpha : alpha*.68,band*3);
                previous=point;
                width=edge;
            }
        }
        Vec3 tip=new Vec3(0,top,0);
        layers.sheet(tip,X.scale(.105),UP.scale(.12),THUNDER_PIXEL_CORONA,ICE,alpha,0);
        layers.sheet(tip,Z.scale(.105),UP.scale(.12),THUNDER_PIXEL_CORONA,CYAN,alpha,1);
        return List.copyOf(out);
    }

    /** Purely cosmetic crossguard capacitor test inlays for Tianxing's inspect: left quillon -> right quillon -> fuller surge. */
    public static List<Quad> inspectInlay(double progress, double tick, boolean reduced) {
        if (progress < 0.14 || progress > 0.80) return List.of();
        var out = new ArrayList<Quad>();
        double fade = progress > 0.68 ? Math.clamp((0.80 - progress) / 0.12, 0.0, 1.0) : 1.0;
        if (progress >= 0.14) {
            double size = (reduced ? 0.042 : 0.042 + 0.008 * Math.sin(tick * 0.7)) * Math.clamp((progress - 0.14) / 0.08, 0.0, 1.0);
            for (double z : new double[]{-.026, .026}) {
                var at = new Vec3(-.104, .156, z);
                inlay(out, at.add(-size, 0, 0), at.add(0, size, 0), at.add(size, 0, 0), at.add(0, -size, 0));
            }
        }
        if (progress >= 0.25) {
            double size = (reduced ? 0.042 : 0.042 + 0.008 * Math.cos(tick * 0.7)) * Math.clamp((progress - 0.25) / 0.08, 0.0, 1.0);
            for (double z : new double[]{-.026, .026}) {
                var at = new Vec3(.104, .156, z);
                inlay(out, at.add(-size, 0, 0), at.add(0, size, 0), at.add(size, 0, 0), at.add(0, -size, 0));
            }
        }
        if (progress >= 0.34 && fade > 0.05) {
            double top = 0.251 + (1.394 - 0.251) * Math.clamp((progress - 0.34) / 0.22, 0.0, 1.0);
            for (double z : new double[]{-.013, .013}) {
                inlay(out, new Vec3(-.016, .251, z), new Vec3(-.008, top, z),
                        new Vec3(.008, top, z), new Vec3(.016, .251, z));
            }
        }
        return List.copyOf(out);
    }

    /** Purely cosmetic twin-spiral lightning climb & tip corona discharge pop during Tianxing's inspect. */
    public static List<Quad> inspectVfx(double progress, double tick, boolean reduced) {
        if (reduced || progress < 0.34 || progress > 0.84) return List.of();
        if (progress <= 0.64) {
            double climb = Math.clamp((progress - 0.34) / 0.24, 0.0, 1.0);
            double top = 0.28 + climb * (1.38 - 0.28);
            double alpha = Math.clamp((progress - 0.34) / 0.08, 0.0, 1.0) * 0.88;
            return winding(tick * 1.4, top, alpha);
        }
        double discharge = (progress - 0.64) / 0.20;
        double alpha = Math.max(0.0, 1.0 - discharge);
        double size = 0.11 + 0.09 * discharge;
        var out = new ArrayList<Quad>();
        var layers = new ThunderLayers(out, tick * 1.6, 1, 48);
        Vec3 tip = new Vec3(0, 1.38, 0);
        layers.sheet(tip, X.scale(size), UP.scale(size * 1.1), THUNDER_PIXEL_CORONA, ICE, alpha, 0);
        layers.sheet(tip, Z.scale(size), UP.scale(size * 1.1), THUNDER_PIXEL_CORONA, CYAN, alpha * 0.82, 1);
        return List.copyOf(out);
    }
}
