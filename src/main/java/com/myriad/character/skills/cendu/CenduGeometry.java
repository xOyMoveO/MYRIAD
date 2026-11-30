package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityMeshBuilder;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.AbilityVfxPayload;
import net.minecraft.world.phys.Vec3;

import java.util.List;

import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Layered copper edges, teal wakes and short pixel fragments for the held tide spear. */
public final class CenduGeometry {
    private static final int IVORY = 0xFFF0CA, COPPER = 0xD59359, TEAL = 0x6BBDBB, SHADE = 0x357883;
    public static final int BUDGET = 144;

    private CenduGeometry() {}

    public static boolean refreshes(AbilityVfxPayload p) {
        return p.theme() == CenduVfx.THEME
                && (p.kind() == SHIELD || p.kind() == BEAM && (p.variant() == 4 || p.angle() == CenduVfx.LOCKED)
                    || p.kind() == ARC && p.life() == 3);
    }

    public static boolean replaces(AbilityVfxPayload next, AbilityVfxPayload old) {
        return refreshes(next) && refreshes(old) && next.owner() == old.owner() && next.variant() == old.variant()
                && next.kind() == old.kind() && next.anchor() == old.anchor()
                && (next.kind() == SHIELD || Math.abs(next.radius() - old.radius()) < .02);
    }

    public static List<Quad> build(AbilityVfxPayload p, float age, boolean reduced) {
        var mesh = new AbilityMeshBuilder(p, age, reduced, BUDGET);
        int frame = Math.min(3, (int) (mesh.progress * 4));
        Vec3 forward = direction(p.from(), p.to());
        switch (p.kind()) {
            case CHARGE -> charge(mesh, p, forward, frame);
            case BEAM -> {
                if (p.variant() == 4) guard(mesh, p, forward, frame);
                else if (p.angle() == CenduVfx.LOCKED) lineWarning(mesh, p, forward, frame);
                else thrust(mesh, p, forward, frame);
            }
            case TRAIL -> wake(mesh, p, forward, frame);
            case ARC -> sweep(mesh, p, forward, frame);
            case BURST -> impact(mesh, p, forward, frame);
            case SHIELD -> shield(mesh, p, frame);
            case SEAL -> refund(mesh, p, frame);
            default -> { }
        }
        return mesh.result();
    }

    private static void charge(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int frame) {
        Vec3 right = side(f), localUp = right.cross(f).normalize();
        double radius = p.radius() * (1.2 - .55 * g.progress);
        g.frame(p.from(), right, localUp, radius, radius, CENDU_RIM, frame, .60);
        g.frame(p.from(), f, localUp, radius * 1.45, radius * .68, CENDU_EDGE, frame, .82);
        if (!g.reduced) g.frame(p.from(), right, localUp, radius * 1.27, radius * 1.27,
                CENDU_FLAKES, frame, .58);
    }

    private static void thrust(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int frame) {
        double length = p.from().distanceTo(p.to());
        if (length < .025) return;
        Vec3 right = side(f), localUp = right.cross(f).normalize();
        Vec3 from = p.from().lerp(p.to(), Math.min(.30, .46 / length) + g.progress * .34);
        Vec3 to = p.to();
        double halfLength = from.distanceTo(to) / 2;
        double width = p.radius() * (1 + .52 * g.progress);
        Vec3 mid = from.lerp(to, .5);
        g.frame(mid, f, localUp, halfLength, width * .82, CENDU_EDGE, frame, .93 * (1 - .3 * g.progress));
        g.line(from.lerp(to, .40), to, localUp, width * .19, IVORY, .91 * (1 - g.progress));
        if (!g.reduced) {
            g.frame(mid, f, right, halfLength, width * 1.35, CENDU_WAKE, frame, .66);
            g.frame(mid.subtract(localUp.scale(width * .46)), f, localUp, halfLength, width * 1.25,
                    CENDU_WAKE, frame, .49);
            if (g.progress > .12) g.frame(from.lerp(to, .76), f, right, halfLength * .43, width * 2.0,
                    CENDU_FLAKES, frame, .67);
        }
    }

    private static void wake(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int frame) {
        if (p.from().distanceToSqr(p.to()) < 1e-8) return;
        Vec3 groundFrom = p.from().add(0, -.31, 0);
        Vec3 groundTo = p.to().add(0, -.31, 0);
        groundFrom = groundFrom.lerp(groundTo, .45 * g.progress);
        Vec3 mid = groundFrom.lerp(groundTo, .5), right = side(f);
        Vec3 rise = right.cross(f).normalize();
        double halfLength = groundFrom.distanceTo(groundTo) * .5;
        double width = (p.variant() == 7 ? .48 : p.variant() == 5 ? .36 : .31) * (1 + .34 * g.progress);
        g.frame(mid, f, right, halfLength, width, CENDU_WAKE, frame, .68);
        int thread = p.variant() == 3 ? TEAL : COPPER;
        double sign = (p.started() & 1) == 0 ? 1 : -1;
        Vec3 offset = right.scale(sign * width * .47);
        g.line(groundFrom.add(offset), groundTo.add(offset), UP, .031, thread, .66 * (1 - g.progress));
        if (!g.reduced) {
            g.frame(mid.add(rise.scale(.08)), f, rise, halfLength, width * .55,
                    p.variant() == 7 ? CENDU_EDGE : CENDU_WAKE, frame, .69);
            g.frame(mid.add(rise.scale(.04)).subtract(offset), f, right, halfLength, width * .68,
                    CENDU_FLAKES, frame, .71 * (1 - .50 * g.progress));
        }
    }

    private static void guard(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int frame) {
        if (p.from().distanceToSqr(p.to()) < 1e-8) return;
        Vec3 right = side(f), bound = right.scale(p.radius());
        Vec3 a = p.from().add(bound), b = p.to().add(bound);
        Vec3 c = p.to().subtract(bound), d = p.from().subtract(bound);
        boolean active = p.angle() == CenduVfx.BRACED;
        g.quad(a, b, c, d, SHADE, active ? .20 : .09, 0);
        g.line(a, b, UP, .035, active ? IVORY : COPPER, .82);
        g.line(d, c, UP, .035, active ? IVORY : COPPER, .82);
        g.line(a, d, UP, .036, COPPER, .84);
        g.line(b, c, UP, .036, COPPER, .84);
        if (!g.reduced) {
            Vec3 mid = p.from().lerp(p.to(), .5).add(0, .014, 0);
            g.frame(mid, f, right, p.from().distanceTo(p.to()) * .5, p.radius() * .94,
                    CENDU_WAKE, frame, active ? .58 : .31);
            Vec3 rail = p.to().add(0, .025, 0);
            g.frame(rail, right, UP, p.radius() * .84, .13,
                    CENDU_EDGE, frame, active ? .79 : .42);
        }
    }

    private static void lineWarning(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int frame) {
        Vec3 from = p.from(), to = p.to(), right = side(f);
        double length = from.distanceTo(to);
        if (length < .025) return;
        g.line(from, to, UP, .055, SHADE, .81);
        g.line(from, to, UP, .022, IVORY, .96);
        Vec3 cap = right.scale(.18);
        g.line(to.subtract(cap), to.add(cap), UP, .032, COPPER, .87);
        if (!g.reduced) {
            g.frame(from.lerp(to, .5).add(0, .014, 0), f, right, length * .5, .19, CENDU_WAKE, frame, .65);
            for (int i = 1; i <= 3; i++) {
                Vec3 center = from.lerp(to, i / 4.0);
                Vec3 left = center.subtract(f.scale(.12)).subtract(right.scale(.11));
                Vec3 edge = center.subtract(f.scale(.12)).add(right.scale(.11));
                g.line(left, center, UP, .028, COPPER, .84);
                g.line(edge, center, UP, .028, COPPER, .84);
            }
        }
    }

    private static void sweep(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int frame) {
        double radians = Math.toRadians(p.angle());
        double start = Math.atan2(f.z, f.x) - radians * .5;
        double radius = p.radius();
        Vec3 center = p.from();
        if (p.life() == 3) {
            boolean outer = radius > 4;
            int segments = g.reduced ? 10 : 16;
            for (int i = 0; i < segments; i++) {
                double a = start + radians * i / segments, b = start + radians * (i + 1.0) / segments;
                Vec3 at = circle(center, radius, a, 0), end = circle(center, radius, b, 0);
                if (outer || i % 2 == 0) g.line(at, end, UP, outer ? .058 : .035, outer ? IVORY : TEAL, .86);
                if (!g.reduced && outer && i % 2 == 0)
                    g.line(circle(center, radius - .15, a, .014), at, UP, .028, COPPER, .74);
            }
            if (outer) {
                g.line(center, circle(center, radius, start, 0), UP, .031, COPPER, .85);
                g.line(center, circle(center, radius, start + radians, 0), UP, .031, COPPER, .85);
            }
            return;
        }
        double lead = Math.min(1, .51 + g.progress * 1.40);
        double tail = Math.max(0, (g.progress - .42) * .72);
        int segments = g.reduced ? 10 : 16;
        for (int i = 0; i < segments; i++) {
            double ta = tail + (lead - tail) * i / segments;
            double tb = tail + (lead - tail) * (i + 1.0) / segments;
            double a = start + radians * ta, b = start + radians * tb;
            double wa = .43 + .43 * Math.sin(Math.PI * i / segments);
            double wb = .43 + .43 * Math.sin(Math.PI * (i + 1.0) / segments);
            strip(g, center, a, b, radius - wa, radius - wb, radius, 0, .042, CENDU_SWEEP, frame,
                    i, segments, .88 * (1 - .35 * g.progress));
            g.line(circle(center, radius, a, .024), circle(center, radius, b, .024), UP,
                    .065, IVORY, .91 * (1 - g.progress));
            if (!g.reduced) {
                strip(g, center, a, b, radius - wa * 1.51, radius - wb * 1.51, radius - .13, -.14, -.098,
                        CENDU_WAKE, frame, i, segments, .76);
                strip(g, center, a, b, radius - .13, radius - .13, radius, -.34, .58,
                        CENDU_SWEEP, frame, i, segments, .88 * (1 - .37 * g.progress));
            }
            if (!g.reduced && i % 4 == 1) {
                double mid = (a + b) / 2;
                Vec3 outward = new Vec3(Math.cos(mid), 0, Math.sin(mid));
                g.frame(circle(center, radius - .15, mid, .10 + .26 * g.progress), side(outward), UP,
                        .23, .23, CENDU_FLAKES, frame, .71);
            }
        }
    }

    private static void strip(AbilityMeshBuilder g, Vec3 center, double a, double b, double innerA, double innerB,
            double outer, double baseY, double edgeY, int material, int frame, int index, int count, double alpha) {
        Vec3 p = circle(center, innerA, a, baseY), q = circle(center, innerB, b, baseY);
        Vec3 r = circle(center, outer, b, edgeY), s = circle(center, outer, a, edgeY);
        float u0 = (frame + (float) index / count) * .25f;
        float u1 = (frame + (float) (index + 1) / count) * .25f;
        // Inset only the outside cell boundaries. Internal adjacent segments keep the same UV edge.
        if (index == 0) u0 += 1f / 1024;
        if (index == count - 1) u1 -= 1f / 1024;
        var opacity = alpha * g.fade;
        g.modelFace(p, q, r, s, material, 0xFFFFFF, opacity, u0, u1, .006f, .994f, false);
        g.modelFace(s, r, q, p, material, 0xFFFFFF, opacity, u0, u1, .006f, .994f, true);
    }

    private static void impact(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int frame) {
        Vec3 center = p.from(), right = side(f), localUp = right.cross(f).normalize();
        boolean tip = p.angle() == CenduVfx.TIP;
        double size = p.radius() * (.72 + .56 * g.progress);
        double flash = Math.max(0, 1 - g.progress * 2.3);
        g.frame(center, right, localUp, size, size, CENDU_IMPACT, frame, (tip ? .97 : .86) * (1 - .38 * g.progress));
        if (flash > 0) g.frame(center, f, localUp, size * .9, size * .67, CENDU_EDGE, frame, flash * .77);
        if (!g.reduced) {
            if (tip) g.frame(center.add(f.scale(.025)), right, localUp, size * 1.28, size * 1.28,
                    CENDU_RIM, frame, .64 * (1 - .4 * g.progress));
            g.frame(center, right, localUp, size * 1.48, size * 1.34, CENDU_FLAKES, frame, .94);
            if (p.angle() != CenduVfx.BASIC) {
                for (int i = 0; i < (tip ? 8 : 4); i++) {
                    double angle = i * 2.39996;
                    Vec3 ray = right.scale(Math.cos(angle)).add(localUp.scale(Math.sin(angle)));
                    Vec3 at = center.add(ray.scale(size * (.21 + .62 * g.progress))).add(f.scale(.08 * g.progress));
                    g.line(at, at.add(ray.scale(size * (.28 - .16 * g.progress))), f,
                            tip ? .033 : .025, i % 3 == 0 ? TEAL : COPPER, .94 * (1 - g.progress));
                }
            }
        }
    }

    private static void refund(AbilityMeshBuilder g, AbilityVfxPayload p, int frame) {
        Vec3 center = p.from();
        double radius = p.radius() * (.64 + .64 * g.progress);
        g.frame(center, X, Z, radius, radius, CENDU_RIM, frame, .76);
        if (!g.reduced) {
            g.frame(center.add(0, .08, 0), X, Z, radius * .80, radius * .80, CENDU_WAKE, frame, .54);
            g.frame(center.add(0, .09 + .22 * g.progress, 0), X, Z, radius * .91, radius * .91,
                    CENDU_FLAKES, frame, .68 * (1 - .36 * g.progress));
        }
    }

    private static void shield(AbilityMeshBuilder g, AbilityVfxPayload p, int frame) {
        Vec3 center = p.from().add(0, .065, 0);
        double radius = p.radius() * (1.23 + .28 * g.progress);
        g.frame(center, X, Z, radius, radius, CENDU_RIM, frame, .81);
        g.ring(center.add(0, .024, 0), radius * .86, .026, TEAL, .79);
        if (!g.reduced) {
            for (int i = 0; i < 3; i++) {
                double a = i * Math.PI * 2 / 3 + g.progress * .53;
                Vec3 radial = new Vec3(Math.cos(a), 0, Math.sin(a));
                Vec3 panel = center.add(radial.scale(radius * .62)).add(0, .48 + .24 * g.progress, 0);
                g.frame(panel, side(radial), UP, .26, .55, CENDU_WAKE, frame, .53);
                g.frame(panel.add(radial.scale(.035)), side(radial), UP, .23, .45,
                        CENDU_FLAKES, frame, .64);
            }
        }
    }
}
