package com.myriad.client.firstperson.hand;

import com.myriad.client.firstperson.AttackTrailMesh;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

import static com.myriad.character.ability.AbilityVfxMaterials.*;
import static com.myriad.character.skills.sulan.WindCastAnimation.*;

/** Armless first-person blade ribbons and skill trails anchored exclusively to the visible blade & core. */
public final class WindHandVfx {
    private static final Vec3 RIGHT = new Vec3(1, 0, 0);
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final AttackTrailMesh.Style[] CUTS = {
            new AttackTrailMesh.Style(WIND_HD_CUT,  WIND_HD_SWEEP_EDGE, 0x7CECC8, 0xF2FFFA, .94f, .020),
            new AttackTrailMesh.Style(WIND_HD_FLOW, WIND_HD_SWEEP_EDGE, 0x84FFD5, 0xECFFFA, .92f, .018),
            new AttackTrailMesh.Style(WIND_HD_CUT,  WIND_HD_SWEEP_EDGE, 0x90FFDC, 0xF7FFFC, .98f, .026),
            // Empowered PA (lunge thrust-flick) & PB (rising-cross heavy cleave): brighter jade-gold-white edge!
            new AttackTrailMesh.Style(WIND_HD_CUT,  WIND_HD_SWEEP_EDGE, 0x4CFFE4, 0xFFFBE6, 1.00f, .034),
            new AttackTrailMesh.Style(WIND_HD_CUT,  WIND_HD_SWEEP_EDGE, 0x52FFEA, 0xFFFCE8, 1.00f, .038)
    };

    private WindHandVfx() {}

    public static List<Quad> geometry(WindHandMotion motion, double now, float equip) {
        return geometry(motion, now, equip, 0.0, false);
    }

    public static List<Quad> geometry(WindHandMotion motion, double now, float equip,
                                      double runBlend, boolean domainActive) {
        var quads = new ArrayList<Quad>();
        // In-flight borrowed-wind boost glow around the celadon core (even while moving or swinging).
        if (motion.boomerangBoosted(now)) {
            var core = WindHandRig.weapon(motion, now, equip, runBlend, domainActive);
            Vec3 mid = transform(core, 0.01f, 0.62f, 0f);
            Vec3 shaft = transformDir(core, 0f, 1f, 0f);
            double pulse = 0.65 + 0.25 * Math.sin(now * 0.72);
            streak(quads, mid, shaft, 0.36, 0.042, WIND_HD_FLOW, now * 1.4, pulse * 0.85);
            streak(quads, mid.add(0, 0.02, -0.02), shaft, 0.44, 0.022, WIND_HD_FILAMENTS, now * 1.8 + 1.5, pulse);
        }

        if (!motion.hasSkill(now)) {
            if (motion.combo() < 0 || now < motion.attackStart() || now >= motion.attackStart() + motion.recovery()) {
                return quads;
            }
            quads.addAll(trail(motion, now, equip, runBlend, domainActive,
                    motion.attackStart(), motion.recovery(),
                    WindHandMotion.CUT_FROM, WindHandMotion.CUT_TO, motion.activeCutSlot()));
            return quads;
        }

        var pose = motion.poseAt(now, runBlend, domainActive);
        int ability = motion.ability(now), phase = motion.signal(now);
        double start = motion.skillStart(), age = now - start;
        var weaponMat = WindHandRig.weapon(motion, now, equip, runBlend, domainActive);
        Vec3 tip = transform(weaponMat, WindHandRig.TIP);
        Vec3 root = transform(weaponMat, WindHandRig.EDGE_ROOT);
        Vec3 shaft = pose.shaft().normalize();

        // Sweeping blade-edge ribbons for Wall (E-A), Boomerang fling (E-B), and R-A planned final-eye finish.
        if (phase == CAST && ability == 4) {
            quads.addAll(trail(motion, now, equip, runBlend, domainActive, start, 7.2, 1.35, 4.25, 2));
        } else if (phase == CAST && ability == 5) {
            quads.addAll(trail(motion, now, equip, runBlend, domainActive, start, 6.2, 1.05, 3.45, 2));
        } else if (phase == DASH_STOP && ability == 6 && motion.stage(now) >= 1) {
            quads.addAll(trail(motion, now, equip, runBlend, domainActive, start, 7.5, 0.15, 2.2, 3));
        } else if (phase == CAST && ability == 7) {
            quads.addAll(trail(motion, now, equip, runBlend, domainActive, start, 7.0, 1.25, 3.7, 1));
        }

        // W: Spirit Wind Throw — 3 staggered forward feather-peel streaks launched directly from the blade tip.
        if (phase == CAST && ability == 3) {
            double alpha = envelope(age, 1.0, 4.6);
            if (alpha > 0.01) {
                for (int i = 0; i < 3; i++) {
                    double seq = Math.clamp((age - (1.2 + i * 0.42)) / 2.2, 0, 1);
                    if (seq <= 0 || seq >= 1) continue;
                    Vec3 at = tip.add(shaft.scale(0.10 + seq * 0.42)).add((i - 1) * 0.045, (1 - i) * 0.025, -0.04 * seq);
                    streak(quads, at, shaft, 0.24, 0.036, WIND_HD_FILAMENTS, age + i, alpha * (1 - seq * 0.7));
                }
            }
        }

        // E-A: Wind Wall — crisp blade-anchored screen airflow accompanying the wide sweep.
        if (phase == CAST && ability == 4) {
            double alpha = envelope(age, 1.3, 5.2);
            streak(quads, root.lerp(tip, 0.60).add(0, 0.03, -0.08), UP, 0.26, 0.095, WIND_HD_FLOW, age, alpha * 0.85);
        }

        // E-B: Boomerang catch — crisp radial feather-snap ring around core (never emitted on dissipate).
        if (phase == BOOMERANG_CATCH) {
            double alpha = envelope(age, 0.8, 4.2);
            if (alpha > 0.01) {
                Vec3 center = root.lerp(tip, 0.55);
                for (int s : new int[]{-1, 1}) {
                    streak(quads, center.add(s * 0.08, 0.03, -0.04),
                            new Vec3(s * 0.85, 0.42, -0.30).normalize(), 0.20, 0.045, WIND_HD_RING_FLECKS, age + s, alpha);
                }
            }
        }

        // R-B: Wind Domain — blade-anchored outward swirl on open or inward converging wisps on collapse.
        if (phase == CAST && ability == 7) {
            double alpha = envelope(age, 0.8, 5.0);
            boolean collapse = motion.stage(now) >= 1;
            Vec3 center = root.lerp(tip, 0.55);
            streak(quads, center.add(collapse ? -.05 : .08, .04, -.06),
                    new Vec3(collapse ? -.82 : .85, collapse ? -.32 : .42, -.20).normalize(),
                    .24, .075, WIND_HD_FLOW, age, alpha);
            streak(quads, tip.add(collapse ? .04 : -.06, .02, -.05),
                    new Vec3(collapse ? .68 : -.56, collapse ? -.48 : .74, -.22).normalize(),
                    .19, .065, WIND_HD_RING_FLECKS, age, alpha);
        }

        // R-A / Q windup gather wisps.
        if (phase == WINDUP) {
            double progress = motion.chargeProgress(now);
            for (int side : new int[]{-1, 1}) {
                Vec3 at = new Vec3(side * (.88 - progress * .28), -.62, -1.32 - .14 * progress);
                streak(quads, at, new Vec3(side * .91, .4, 0), .28, .044,
                        WIND_HD_FILAMENTS, now + side, .17 + progress * .54);
            }
        }

        // Q / R-A active dash wind lanes + tip needle.
        if (inMotion(phase)) {
            double power = Math.clamp(age / 1.2, 0, 1);
            for (int side : new int[]{-1, 1}) {
                Vec3 at = new Vec3(side * .90, -.42, -1.28);
                Vec3 lane = new Vec3(-side * .32, .08, -.943);
                streak(quads, at, lane, ability == 2 ? .60 : .74, .068, WIND_HD_FLOW, now + side, power * .72);
                streak(quads, at.add(side * .13, -.07, .03), lane, .66, .046,
                        WIND_HD_FILAMENTS, now + 2 * side, power * .66);
            }
            if (ability == 2) {
                streak(quads, tip.add(0, -.005, -.14), shaft, .38, .052, WIND_HD_NEEDLE, now, power * .90);
            }
        }
        return quads;
    }

    private static List<Quad> trail(WindHandMotion motion, double now, float equip,
                                    double runBlend, boolean domainActive,
                                    double start, double duration, double from, double to, int cutSlot) {
        int styleIdx = Math.clamp(cutSlot, 0, CUTS.length - 1);
        var samples = AttackTrailMesh.samples(now, start, duration, from / duration, to / duration, tick -> {
            var weapon = WindHandRig.weapon(motion, tick, equip, runBlend, domainActive);
            Vec3 root = styleIdx >= 2
                    ? WindHandRig.EDGE_ROOT
                    : WindHandRig.EDGE_ROOT.lerp(WindHandRig.TIP, styleIdx == 0 ? .14 : .18);
            return AttackTrailMesh.slice(weapon, WindHandRig.vector(root), WindHandRig.vector(WindHandRig.TIP), tick);
        });
        var quads = new ArrayList<>(AttackTrailMesh.build(samples, now, CUTS[styleIdx],
                cell(now * .94), cell(now * 1.3 + 2)));
        // Crisp outer wind scraps riding the same tip arc.
        for (int i = 3; i + 1 < samples.size() && quads.size() < AttackTrailMesh.MAX_QUADS; i += 4) {
            var sample = samples.get(i);
            Vec3 travel = samples.get(i + 1).outer().subtract(sample.outer());
            if (travel.lengthSqr() < 1e-6) continue;
            Vec3 out = sample.outer().subtract(sample.inner()).normalize();
            streak(quads, sample.outer().add(out.scale(.024)), travel.normalize(),
                    styleIdx >= 3 ? .095 : .072, styleIdx >= 3 ? .024 : .019,
                    WIND_HD_FILAMENTS, now + i, .62 * (1 - (now - sample.tick()) / AttackTrailMesh.LIFE));
        }
        return quads;
    }

    private static Vec3 transform(org.joml.Matrix4f m, Vec3 p) {
        var v = m.transformPosition(new Vector3f((float) p.x, (float) p.y, (float) p.z));
        return new Vec3(v.x, v.y, v.z);
    }

    private static Vec3 transform(org.joml.Matrix4f m, float x, float y, float z) {
        var v = m.transformPosition(new Vector3f(x, y, z));
        return new Vec3(v.x, v.y, v.z);
    }

    private static Vec3 transformDir(org.joml.Matrix4f m, float x, float y, float z) {
        var v = m.transformDirection(new Vector3f(x, y, z)).normalize();
        return new Vec3(v.x, v.y, v.z);
    }

    private static double envelope(double age, double start, double end) {
        return Math.min(Math.clamp((age - start) / .55, 0, 1), Math.clamp((end - age) / 1.45, 0, 1));
    }

    private static AttackTrailMesh.Cell cell(double clock) {
        float start = (Math.floorMod((int) clock, 4) * 128 + .5f) / 512;
        return new AttackTrailMesh.Cell(start, start + 127f / 512, .5f / 128, 127.5f / 128);
    }

    private static void streak(List<Quad> quads, Vec3 at, Vec3 direction, double length, double width,
                               int material, double clock, double opacity) {
        if (opacity < .01 || quads.size() + 2 > AttackTrailMesh.MAX_QUADS) return;
        Vec3 along = direction.scale(length);
        Vec3 across = direction.cross(new Vec3(0, 0, 1));
        if (across.lengthSqr() < .01) across = Math.abs(direction.y) < .5 ? UP : RIGHT;
        across = across.normalize().scale(width);
        Vec3 a = at.subtract(along).subtract(across), b = at.add(along).subtract(across);
        Vec3 c = at.add(along).add(across), d = at.subtract(along).add(across);
        var uv = cell(clock);
        quads.add(new Quad(a, b, c, d, 0xF0FFFC, (float) opacity, material, false, uv.u0(), uv.u1(), uv.v0(), uv.v1()));
        quads.add(new Quad(d, c, b, a, 0xF0FFFC, (float) opacity, material, true, uv.u0(), uv.u1(), uv.v0(), uv.v1()));
    }
}
