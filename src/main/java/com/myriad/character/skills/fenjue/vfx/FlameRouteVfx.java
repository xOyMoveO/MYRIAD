package com.myriad.character.skills.fenjue.vfx;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityVfxGeometry.BURST;
import static com.myriad.character.ability.AbilityVfxMaterials.FENJUE_GROUND;

/** W is a capsule, the Q wave is a straight corridor. Only live paths get a closed outline. */
public final class FlameRouteVfx {
    public static final int FLOW = 351, MAGMA = 352, IGNITE = 353, COOL = 354,
            WAVE_AIM = 355, WAVE_HIT = 356, LAND = 357;
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private FlameRouteVfx() {}

    public static boolean owns(AbilityVfxPayload p) {
        if (p.theme() != 2 || p.kind() != BURST) return false;
        return switch ((int)p.angle()) {
            case FLOW, MAGMA, IGNITE, COOL, LAND -> p.variant() == 3;
            case WAVE_AIM, WAVE_HIT -> p.variant() == 2;
            default -> false;
        };
    }

    public static boolean persistent(AbilityVfxPayload p) {
        return owns(p) && (p.angle() == FLOW || p.angle() == MAGMA || p.angle() == WAVE_AIM);
    }

    public static List<Quad> build(AbilityVfxPayload p, float age, boolean low) {
        if (!owns(p) || !p.valid() || age < 0 || age >= p.life()) return List.of();
        var out = new ArrayList<Quad>(96);
        int mode = (int)p.angle();
        Vec3 a = p.from(), b = p.to();
        Vec3 along = b.subtract(a).multiply(1, 0, 1);
        double length = along.length();
        Vec3 f = length < .001 ? new Vec3(0,0,1) : along.scale(1 / length);
        Vec3 side = f.cross(UP);
        float progress = age / p.life(), fade = 1 - progress;
        double r = p.radius();
        if (mode == LAND) {
            arc(out, a, f, side, r, .105, 0, 2 * Math.PI, 32, 0xffb13b, fade);
            return out;
        }
        boolean magma = mode == MAGMA;
        boolean trail = magma || mode == FLOW;
        boolean warn = mode == WAVE_AIM;
        int tint = magma ? 0xe95521 : warn ? 0xffbe55 : 0xef7a30;
        int steps = Math.clamp((int)Math.ceil(length / .56), 1, 20);
        if (trail && length < .04) {
            arc(out, a, f, side, r, .08, 0, 2 * Math.PI, 20, tint, .9f);
            return out;
        }
        if (trail) {
            arc(out, a, f, side, r, .074, Math.PI / 2, Math.PI * 1.5, 10, tint, .9f);
            arc(out, b, f, side, r, .074, -Math.PI / 2, Math.PI / 2, 10, tint, .9f);
        }
        var seam = new ArrayList<Vec3>();
        seam.add(a);
        for (int i = 0; i < steps; i++) {
            Vec3 start = a.lerp(b, i / (double)steps);
            Vec3 end = a.lerp(b, (i + 1d) / steps);
            Vec3 at = start.lerp(end, .5);
            double shimmer = .5 + .5 * Math.sin(1.5 * i - age * .41);
            if (trail || warn) {
                for (int sign = -1; sign <= 1; sign += 2) {
                    Vec3 offset = side.scale(sign * (r - .04));
                    if (warn) {
                        line(out,start.add(offset),start.lerp(end,.62).add(offset),.068,tint,.86f);
                    } else {
                        // Keep the outside of the capsule readable while its inner ash edge breaks up.
                        double notch=.5+.5*Math.sin(i*3.71+sign*1.9+p.instance()*.14);
                        var lip=start.lerp(end,.74+.24*notch).add(offset.scale(1-.09*notch));
                        line(out,start.add(offset),lip,.035+.052*notch,tint,
                                (.45f+.32f*(float)shimmer)*Math.min(1,fade*5));
                    }
                    if (magma && i % 2 == 0) {
                        line(out, at.add(offset), end.add(offset.scale(.76)), .065, 0xffc054, .85f);
                    }
                }
            }
            if (warn && i % 3 == 1) {
                for (int sign = -1; sign <= 1; sign += 2)
                    line(out, start.add(side.scale(.38 * sign)), end, .075, 0xffed9a, .86f);
            }
            if (trail || mode == WAVE_HIT) {
                seam.add(i == steps - 1 ? b : end.add(side.scale(.18 * Math.sin(i * 2.4))));
            }
            if (trail && (!low || i % 3 == 0)) {
                double h = ((magma ? .54 : .29) + shimmer * .34) * (1-.42*progress);
                var root=at.add(side.scale(.48 * Math.sin(i * 1.8)));
                if(!low && i%2==0) FlameGroundFlipbook.pool(out,root,.34,age+i,.64*Math.min(1,fade*4),176);
                FlameMajorVfx.fire(out, root.add(0,-.10*h,0), side.add(f.scale(Math.sin(i * 2.1))),
                        .37, h, age + i, (magma ? .79 : .61)*Math.min(1,fade*4), 176);
            } else if (mode == IGNITE || mode == WAVE_HIT) {
                // The full line resolves immediately. The travelling accent carries no hit delay.
                float local = Math.clamp(1 - Math.abs(progress - .55f * i / steps) * 1.65f, mode == WAVE_HIT ? .25f : 0f, 1f);
                if (mode == IGNITE) {
                    Vec3 branch = side.scale(.38 * Math.sin(2.4 * i));
                    line(out, start, at.add(branch), .085 + .11 * local, 0xffc254, fade * .89f);
                    line(out, at.add(branch), end, .085 + .11 * local, 0xffdb87, fade * .89f);
                } else if (fade > .35f && (!low || i % 2 == 0)) {
                    for (int sign = -1; sign <= 1; sign += 2) {
                        Vec3 offset = side.scale(sign * (r - .04));
                        line(out, start.add(offset), end.add(offset), .082, 0xffb339, (fade - .35f) * 1.15f);
                    }
                }
                if (!low || i % 2 == 0) {
                    FlameMajorVfx.fire(out, at, side.add(f.scale(i % 2 == 0 ? .7 : -.7)), .52,
                            .26 + local * .95, age + i, Math.min(1f, (.15f + local * .85f) * fade * 1.35f), 176);
                }
            } else if (mode == COOL && i % 2 == 0) {
                line(out, at, at.lerp(end, .45), .048, 0xb77b54, fade * .53f);
            }
        }
        if (trail || mode == WAVE_HIT)
            out.addAll(FlameFissureMesh.build(seam, mode == WAVE_HIT ? .43 : magma ? .28 : .15, trail ? .9f : fade, low, p.instance()));
        if (warn || mode == WAVE_HIT) {
            if (length < .01) return List.of();
            out.replaceAll(q -> new Quad(clip(q.a(), a, f, length), clip(q.b(), a, f, length),
                    clip(q.c(), a, f, length), clip(q.d(), a, f, length), q.color(), q.alpha(),
                    q.material(), q.reverseV(), q.startU(), q.endU(), q.startV(), q.endV()));
        }
        return out;
    }

    private static Vec3 clip(Vec3 point, Vec3 origin, Vec3 forward, double length) {
        double along = point.subtract(origin).dot(forward);
        return point.add(forward.scale(Math.clamp(along, 0, length) - along));
    }

    private static void arc(List<Quad> out, Vec3 center, Vec3 f, Vec3 side, double radius, double width,
                            double start, double end, int steps, int color, float alpha) {
        Vec3 last = null;
        for (int i = 0; i <= steps; i++) {
            double angle = start + (end - start) * i / steps;
            Vec3 point = center.add(f.scale(Math.cos(angle) * (radius - width / 2)))
                    .add(side.scale(Math.sin(angle) * (radius - width / 2)));
            if (last != null) line(out, last, point, width, color, alpha);
            last = point;
        }
    }

    private static void line(List<Quad> out, Vec3 a, Vec3 b, double width, int color, float alpha) {
        Vec3 cross = b.subtract(a).cross(UP);
        if (cross.lengthSqr() < 1e-8 || alpha <= 0) return;
        Vec3 s = cross.normalize().scale(width / 2);
        out.add(new Quad(a.subtract(s), a.add(s), b.add(s), b.subtract(s), color, alpha,
                FENJUE_GROUND, false, .375f, .625f, .375f, .625f));
    }
}
