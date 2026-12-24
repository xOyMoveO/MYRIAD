package com.myriad.client.firstperson.hand;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import org.joml.Vector3f;

import static com.myriad.character.ability.AbilityVfxMaterials.*;
import static com.myriad.character.skills.xuanchen.InkCastAnimation.*;

public final class InkHandEffects {
    private static final Vec3 U = new Vec3(1, 0, 0);
    private static final Vec3 V = new Vec3(0, 1, 0);

    private InkHandEffects() {}

    public static List<Quad> geometry(InkHandMotion motion, double now, float equip) {
        var quads = new ArrayList<Quad>();
        var pose = motion.pose(now);
        int phase = motion.phase(now), ability = motion.ability(now);
        double age = motion.age(now);
        // Middle of the model's front paper clips, shared by the weapon and effect poses.
        var anchor = InkHandRig.flag(pose, equip).transformPosition(new Vector3f(.04f, .916f, -.064f));
        Vec3 left = new Vec3(anchor.x, anchor.y, anchor.z);
        if (phase == WINDUP) {
            double rank = motion.progress(now);
            Vec3 between = left.add(0, 0, -.02);
            mark(quads, between.add(0, .025, -.07), .12 + .065 * rank, .044, -.24, INK_HD_BRUSH, now, .40 + .55 * rank);
            mark(quads, between.add(.01, .048, -.073), .10 + .05 * rank, .04, -.21, INK_HD_GILT, now, .39 + .52 * rank);
        } else if (phase == RELEASE || phase == SELF || phase == BASIC) {
            double flash = envelope(age, ability == 6 ? 4.7 : 3.6);
            switch (ability) {
                case 2 -> {
                    mark(quads, left.add(0, .018, -.07), .146, .038, .45, INK_HD_CHAIN, age, flash);
                    mark(quads, left.add(.027, .032, -.072), .120, .025, .45, INK_HD_GILT, age + 2, flash * .82);
                }
                case 3 -> {
                    mark(quads, left.add(.02, .035, 0), .097, .074, .18, INK_HD_STAMP, age, flash * .9);
                    mark(quads, left.add(.026, .046, -.012), .118, .075, .22, INK_HD_GILT, age + 1, flash);
                }
                case 4 -> folded(quads, left, .105, phase == SELF ? -.46 : .42, age, flash);
                case 5 -> mark(quads, left.add(0,-.025,0), .128, .047, -.12, INK_HD_STAMP, age, flash);
                case 6 -> {
                    mark(quads, left, .105, .074, -.43, INK_HD_PAPER, age, flash);
                    mark(quads, left.add(-.07, .09, -.10),
                            .18, .052, .22, INK_HD_FIBERS, age + 1, flash * .90);
                }
                case 7 -> cross(quads, left, age, flash);
                case 8 -> folded(quads, left.add(.025, .018, -.11 * age), .060, .36, age, flash);
                case 9 -> {
                    mark(quads, left.add(.015, -.012, -.05), .195, .040, .05, INK_HD_BRUSH, age, flash);
                    mark(quads, left.add(.026, .015, -.054), .138, .028, .10, INK_HD_FIBERS, age + 1, flash);
                    mark(quads, left.add(.087, .023, -.115), .069, .042, .28, INK_HD_SCRAPS, age + 1, flash * .83);
                }
                case 10 -> {
                    folded(quads, left.add(.018, .022, -.07), .085, -.10, age, flash);
                    mark(quads, left.add(.08, .045, -.084), .12, .095, .28, INK_HD_SCRAPS, age + 1, flash * .85);
                }
                default -> { }
            }
        }
        double activated = motion.flashAge(now);
        if (activated >= 0 && activated < 3.3) {
            Vec3 at = left.add(-.035,.04,-.06);
            double fade = envelope(activated, 3.3);
            if (motion.flashAbility() == 5) mark(quads, at, .115, .077, .17, INK_HD_GILT, activated, fade);
            if (motion.flashAbility() == 7) cross(quads, at, activated, fade);
        }
        return quads;
    }

    private static double envelope(double age, double end) {
        return Math.clamp(Math.min(.33 + age, (end - age) / 1.7), 0, 1);
    }

    private static void folded(List<Quad> quads, Vec3 origin, double radius, double angle, double age, double brightness) {
        mark(quads, origin, radius * 1.75, radius * .50, angle, INK_HD_BRUSH, age + 1, brightness * .83);
        mark(quads, origin.add(.020, .009, -.009), radius, radius * .79, angle, INK_HD_PAPER, age, brightness);
        mark(quads, origin.add(.035, .018, -.014), radius * 1.04, radius * .83, angle, INK_HD_GILT, age + 2, brightness * .83);
    }

    private static void cross(List<Quad> quads, Vec3 origin, double age, double brightness) {
        mark(quads, origin, .115, .035, .52, INK_HD_BRUSH, age, brightness);
        mark(quads, origin.add(0,.008,-.007), .115, .031, -.66, INK_HD_GILT, age + 1, brightness * .9);
    }

    private static void mark(List<Quad> quads, Vec3 at, double w, double h, double tilt,
                             int texture, double phase, double alpha) {
        mark(quads, at, w, h, tilt, texture, phase, alpha, 0xFFF7E0);
    }

    private static void mark(List<Quad> quads, Vec3 at, double w, double h, double tilt,
                             int texture, double phase, double alpha, int tint) {
        if (alpha < .01 || at.z > -.2) return;
        Vec3 x = U.scale(Math.cos(tilt) * w).add(V.scale(Math.sin(tilt) * w));
        Vec3 y = V.scale(Math.cos(tilt) * h).subtract(U.scale(Math.sin(tilt) * h));
        Vec3 a = at.subtract(x).subtract(y), b = at.add(x).subtract(y);
        Vec3 c = at.add(x).add(y), d = at.subtract(x).add(y);
        float u0 = (Math.floorMod((int)Math.floor(phase * 1.15), 4) * 128 + .5f) / 512;
        float u1 = u0 + 127f / 512, v0 = .5f / 128, v1 = 1 - v0;
        quads.add(new Quad(a,b,c,d,tint,(float)alpha,texture,false,u0,u1,v0,v1));
        quads.add(new Quad(d,c,b,a,tint,(float)alpha,texture,true,u0,u1,v0,v1));
    }

    /**
     * Pure-math ink calligraphy, vermilion seal inscription, orbiting folded talismans, and live
     * Ink Portal / Refraction linkage during Xuanchen's 「玄阵 · 展幡点印」 weapon inspect.
     */
    public static List<Quad> inspectGeometry(InkHandMotion motion, double now, float equip,
                                             boolean portalActive, boolean refractReady, boolean reduced) {
        double prog = motion.inspectProgress(now);
        if (prog <= 0.14 || prog >= 0.90) return List.of();
        var pose = motion.pose(now);
        // Center on the white hanging calligraphy paper face (below the dark wooden top crossbar).
        var anchor = InkHandRig.flag(pose, equip).transformPosition(new Vector3f(.02f, .68f, -.04f));
        Vec3 face = new Vec3(anchor.x, anchor.y, anchor.z);
        if (!Double.isFinite(face.x) || !Double.isFinite(face.y) || !Double.isFinite(face.z) || face.z > -.22) {
            return List.of();
        }
        var quads = new ArrayList<Quad>(36);

        // 1. Calligraphy stroke & bright vermilion/gilt seal inscription cleanly IN FRONT (+Z) of the white paper face (0.16..0.50).
        if (prog >= 0.16 && prog <= 0.50) {
            double u = (prog - 0.16) / 0.34;
            double env = Math.sin(Math.PI * Math.clamp(u, 0.0, 1.0));
            double sweepX = (u - 0.5) * 0.10;
            mark(quads, face.add(sweepX, 0.005, 0.072), 0.175, 0.048, 0.24 - 0.45 * u,
                    INK_HD_BRUSH, now * 0.55, 0.90 * env, 0x262934);
            if (prog >= 0.22) {
                double su = Math.clamp((prog - 0.22) / 0.28, 0.0, 1.0);
                double sEnv = Math.sin(Math.PI * su);
                mark(quads, face.add(0.006, 0.008, 0.084), 0.118, 0.090, 0.10,
                        INK_HD_STAMP, now * 0.35, 0.96 * sEnv, 0xFF5842);
                mark(quads, face.add(0.010, 0.012, 0.092), 0.135, 0.098, 0.16,
                        INK_HD_GILT, now * 0.45 + 1, (refractReady ? 0.98 : 0.88) * sEnv,
                        refractReady ? 0xFFE699 : 0xFFF7E0);
                if (refractReady) {
                    // Empowered refraction adds a bold counter-rotated gilt double-seal halo in front of the banner.
                    mark(quads, face.add(0.010, 0.012, 0.100), 0.168, 0.124, -0.34,
                            INK_HD_GILT, now * 0.55 + 2, 0.95 * sEnv, 0xFFE699);
                }
            }
        }

        // 2. Orbiting detached paper talismans OUTSIDE the wooden banner frame (0.20..0.72).
        if (prog >= 0.20 && prog <= 0.72) {
            double u = (prog - 0.20) / 0.52;
            double env = Math.sin(Math.PI * Math.clamp(u, 0.0, 1.0));
            int papers = reduced ? 2 : 3;
            double r = 0.235 + 0.032 * env;
            double spin = now * 0.18;
            for (int i = 0; i < papers; i++) {
                double a = spin + i * (Math.PI * 2.0 / papers);
                Vec3 pt = face.add(Math.cos(a) * r, Math.sin(a) * r * 0.78 + 0.02, 0.055 + Math.sin(a) * 0.025);
                double tilt = 0.35 * Math.cos(a);
                mark(quads, pt, 0.064, 0.048, tilt, INK_HD_PAPER, now * 0.4 + i, 0.92 * env);
                if (!reduced) {
                    mark(quads, pt.add(0.008, 0.005, 0.010), 0.068, 0.052, tilt,
                            INK_HD_GILT, now * 0.4 + i + 1, (refractReady ? 0.92 : 0.70) * env,
                            refractReady ? 0xFFE699 : 0xFFF7E0);
                }
            }
            // Live Ink Portal linkage: tall vertical ink-and-gold portal gate pillars flanking OUTSIDE the banner.
            if (portalActive) {
                for (int side : new int[]{-1, 1}) {
                    Vec3 stele = face.add(side * 0.245, 0.015, 0.064);
                    mark(quads, stele, 0.175, 0.036, Math.PI * 0.5, INK_HD_BRUSH, now * 0.4 + side, 0.90 * env, 0x262934);
                    mark(quads, stele.add(0, 0, 0.012), 0.165, 0.026, Math.PI * 0.5,
                            INK_HD_GILT, now * 0.5, 0.94 * env, 0xFFE699);
                }
            }
        }

        // 3. Sweeping ink fibers & fluttering paper scraps during the mid-spin axial twirl (0.42..0.72).
        if (!reduced && prog >= 0.42 && prog <= 0.72) {
            double u = (prog - 0.42) / 0.30;
            double env = Math.sin(Math.PI * Math.clamp(u, 0.0, 1.0));
            mark(quads, face.add(-0.04, 0.04, 0.088), 0.235, 0.074, 0.28 + u * 0.65,
                    INK_HD_FIBERS, now * 0.7, 0.96 * env, 0x2A2D38);
            mark(quads, face.add(0.08, 0.03, 0.095), 0.145, 0.105, -0.22,
                    INK_HD_SCRAPS, now * 0.7 + 1, 0.94 * env, 0xFFF7E0);
            mark(quads, face.add(-0.08, -0.03, 0.082), 0.168, 0.056, -0.35,
                    INK_HD_GILT, now * 0.65 + 2, 0.90 * env, 0xFFE699);
        }

        // 4. Crisp vermilion-gilt confirmation stamp on settle plant (0.72..0.88).
        if (prog >= 0.72 && prog <= 0.88) {
            double u = (prog - 0.72) / 0.16;
            double env = Math.sin(Math.PI * Math.clamp(u, 0.0, 1.0));
            mark(quads, face.add(0, 0.01, 0.078), 0.128, 0.090, 0.12,
                    INK_HD_STAMP, now * 0.5, 0.96 * env, 0xFF5842);
            mark(quads, face.add(0.006, 0.015, 0.086), 0.142, 0.098, 0.15,
                    INK_HD_GILT, now * 0.5 + 1, 0.95 * env, 0xFFE699);
        }
        return quads;
    }
}
