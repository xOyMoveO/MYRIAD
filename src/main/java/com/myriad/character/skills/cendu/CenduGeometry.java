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
    private static final int IVORY = 0xFFF8DF, COPPER = 0xFFB66E, TEAL = 0x81F0E8, SHADE = 0x357883;
    private static final int WARM_LIGHT = 0xFFAE57, TIDE_LIGHT = 0x45DCD7;
    public static final int BUDGET = 160;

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
        g.frame(p.from(), right, localUp, radius, radius, CENDU_RIM, frame, .85);
        g.frame(p.from(), right, localUp, radius * 1.15, radius * 1.15,
                CENDU_GLOW_BURST, frame, IVORY, .50 + .29 * g.progress);
        g.frame(p.from(), f, localUp, radius * 1.55, radius * .78, CENDU_EDGE, frame, .96);
        if (!g.reduced) {
            g.frame(p.from(), right, localUp, radius * 1.50, radius * 1.50, CENDU_GLOW_RIM, frame, TIDE_LIGHT, .45);
            g.frame(p.from(), right, localUp, radius * 1.65, radius * 1.38, CENDU_FLAKES, frame, .84);
        }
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
        g.frame(mid, f, localUp, halfLength, width * 1.20, CENDU_EDGE, frame, .99 * (1 - .19 * g.progress));
        g.line(from.lerp(to, .24), to, localUp, width * .30, IVORY, .98 * (1 - .68 * g.progress));
        g.frame(mid, f, localUp, halfLength, width * 2.38, CENDU_GLOW_LINE, frame, WARM_LIGHT, .72);
        double tip = 1 - .74 * g.progress;
        g.frame(to, right, localUp, width * 1.72, width * 1.34, CENDU_GLOW_BURST, frame, IVORY, tip * .78);
        if (!g.reduced) {
            g.frame(mid, f, right, halfLength, width * 1.95, CENDU_WAKE, frame, .88);
            Vec3 under = mid.subtract(localUp.scale(width * .54));
            g.frame(under, f, localUp, halfLength, width * 1.60, CENDU_WAKE, frame, .72);
            g.frame(under, f, right, halfLength, width * 2.45, CENDU_GLOW_LINE, frame, TIDE_LIGHT, .65);
            if (g.progress > .12) g.frame(from.lerp(to, .71), f, right, halfLength * .49, width * 2.60,
                    CENDU_FLAKES, frame, .90);
        }
    }

    private static void wake(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int frame) {
        if (p.from().distanceToSqr(p.to()) < 1e-8) return;
        Vec3 groundFrom = p.from().add(0, -.31, 0);
        Vec3 groundTo = p.to().add(0, -.31, 0);
        Vec3 mid = groundFrom.lerp(groundTo, .5), right = side(f);
        Vec3 rise = right.cross(f).normalize();
        double halfLength = groundFrom.distanceTo(groundTo) * .5;
        boolean dash = p.variant() == 7, retreat = p.variant() == 3;
        double baseWidth = dash ? .58 : retreat ? .43 : .49;
        double width = baseWidth * (1 + .42 * g.progress);
        g.frame(mid, f, right, halfLength, width, CENDU_WAKE, frame, .87);
        int thread = retreat ? TEAL : COPPER;
        Vec3 offset = right.scale(baseWidth * .47);
        // Consecutive authoritative steps share endpoints. Keep the spine continuous as the spray fades.
        g.line(groundFrom, groundTo, UP, .033, retreat ? IVORY : TEAL, .74 * (1 - .64 * g.progress));
        g.line(groundFrom.add(offset), groundTo.add(offset), UP, .045, thread, .86 * (1 - .73 * g.progress));
        g.frame(mid.add(0, .018, 0), f, right, halfLength, width * 1.36,
                CENDU_GLOW_LINE, frame, retreat ? TIDE_LIGHT : WARM_LIGHT, .62);
        if (!g.reduced) {
            Vec3 lifted = mid.add(rise.scale(dash ? .40 : .17));
            g.frame(lifted, f, rise, halfLength, width * .91, retreat ? CENDU_WAKE : CENDU_EDGE, frame, .87);
            g.frame(lifted.subtract(offset.scale(.70)), f, rise, halfLength, width * 1.09,
                    CENDU_GLOW_LINE, frame, dash ? IVORY : TIDE_LIGHT, dash ? .72 : .52);
            if (g.progress > .15) {
                double alternation = (p.started() & 1) == 0 ? 1 : -1;
                var spray = mid.add(rise.scale(.12 + .30 * g.progress)).add(offset.scale(alternation));
                g.frame(spray, f, right, halfLength * (1 - .36 * g.progress), width,
                        CENDU_FLAKES, frame, .92 * (1 - .38 * g.progress));
            }
        }
    }

    private static void guard(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int frame) {
        if (p.from().distanceToSqr(p.to()) < 1e-8) return;
        Vec3 right = side(f), bound = right.scale(p.radius());
        Vec3 a = p.from().add(bound), b = p.to().add(bound);
        Vec3 c = p.to().subtract(bound), d = p.from().subtract(bound);
        boolean active = p.angle() == CenduVfx.BRACED;
        g.quad(a, b, c, d, SHADE, active ? .20 : .09, 0);
        g.line(a, b, UP, .045, active ? IVORY : COPPER, .91);
        g.line(d, c, UP, .045, active ? IVORY : COPPER, .91);
        g.line(a, d, UP, .045, COPPER, .90);
        g.line(b, c, UP, .045, COPPER, .90);
        if (!g.reduced) {
            Vec3 mid = p.from().lerp(p.to(), .5).add(0, .014, 0);
            g.frame(mid, f, right, p.from().distanceTo(p.to()) * .5, p.radius() * .94,
                    CENDU_WAKE, frame, active ? .58 : .31);
            Vec3 rail = p.to().add(0, .025, 0);
            g.frame(rail, right, UP, p.radius() * .84, .13,
                    CENDU_EDGE, frame, active ? .79 : .42);
            if (active) {
                g.frame(rail, right, UP, p.radius(), .21, CENDU_GLOW_LINE, frame, WARM_LIGHT, .60);
                g.frame(mid, f, right, p.from().distanceTo(p.to()) * .5, p.radius() * .85,
                        CENDU_GLOW_LINE, frame, TIDE_LIGHT, .28);
            }
        }
    }

    private static void lineWarning(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int frame) {
        Vec3 from = p.from(), to = p.to(), right = side(f);
        double length = from.distanceTo(to);
        if (length < .025) return;
        g.line(from, to, UP, .069, SHADE, .87);
        g.line(from, to, UP, .035, IVORY, .98);
        Vec3 cap = right.scale(.18);
        g.line(to.subtract(cap), to.add(cap), UP, .032, COPPER, .87);
        if (!g.reduced) {
            g.frame(from.lerp(to, .5).add(0, .014, 0), f, right, length * .5, .19, CENDU_WAKE, frame, .65);
            g.frame(from.lerp(to, .5).add(0, .024, 0), f, right, length * .5, .16,
                    CENDU_GLOW_LINE, frame, TIDE_LIGHT, .42);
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
        int segments = g.reduced ? 10 : 12;
        for (int i = 0; i < segments; i++) {
            double ta = tail + (lead - tail) * i / segments;
            double tb = tail + (lead - tail) * (i + 1.0) / segments;
            double a = start + radians * ta, b = start + radians * tb;
            double wa = .43 + .43 * Math.sin(Math.PI * i / segments);
            double wb = .43 + .43 * Math.sin(Math.PI * (i + 1.0) / segments);
            strip(g, center, a, b, radius - wa, radius - wb, radius, 0, .042, CENDU_SWEEP, frame,
                    i, segments, 0xFFFFFF, .98 * (1 - .27 * g.progress));
            g.line(circle(center, radius, a, .024), circle(center, radius, b, .024), UP,
                    .080, IVORY, .99 * (1 - .77 * g.progress));
            strip(g, center, a, b, radius - .13, radius - .13, radius, -.40, .75,
                    CENDU_GLOW_LINE, frame, i, segments, WARM_LIGHT, .77 * (1 - .44 * g.progress));
            if (!g.reduced) {
                strip(g, center, a, b, radius - wa * 1.77, radius - wb * 1.77, radius - .26, -.23, -.13,
                        CENDU_WAKE, frame, i, segments, 0xFFFFFF, .94);
                strip(g, center, a, b, radius - .70, radius - .70, radius - .26, -.53, -.11,
                        CENDU_GLOW_LINE, frame, i, segments, TIDE_LIGHT, .38 + .28 * g.progress);
                strip(g, center, a, b, radius - .15, radius - .15, radius, -.34, .67,
                        CENDU_SWEEP, frame, i, segments, 0xFFFFFF, .95 * (1 - .33 * g.progress));
            }
            if (!g.reduced && i % 4 == 1) {
                double mid = (a + b) / 2;
                Vec3 outward = new Vec3(Math.cos(mid), 0, Math.sin(mid));
                g.frame(circle(center, radius - .20, mid, .14 + .39 * g.progress), side(outward), UP,
                        .34, .32, CENDU_FLAKES, frame, .96);
                Vec3 spray = circle(center, radius - .64 + .35 * g.progress, mid, -.20 + .24 * g.progress);
                g.line(spray, spray.add(side(outward).scale(.26)).add(0, .19, 0), outward,
                        .048, i % 8 == 1 ? TEAL : IVORY, .88 * (1 - .58 * g.progress));
            }
        }
    }

    private static void strip(AbilityMeshBuilder g, Vec3 center, double a, double b, double innerA, double innerB,
            double outer, double baseY, double edgeY, int material, int frame, int index, int count, int tint, double alpha) {
        Vec3 p = circle(center, innerA, a, baseY), q = circle(center, innerB, b, baseY);
        Vec3 r = circle(center, outer, b, edgeY), s = circle(center, outer, a, edgeY);
        float u0 = (frame + (float) index / count) * .25f;
        float u1 = (frame + (float) (index + 1) / count) * .25f;
        // Inset only the outside cell boundaries. Internal adjacent segments keep the same UV edge.
        if (index == 0) u0 += 1f / 1024;
        if (index == count - 1) u1 -= 1f / 1024;
        var opacity = alpha * g.fade;
        g.modelFace(p, q, r, s, material, tint, opacity, u0, u1, .006f, .994f, false);
        g.modelFace(s, r, q, p, material, tint, opacity, u0, u1, .006f, .994f, true);
    }

    private static void impact(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int frame) {
        Vec3 center = p.from(), right = side(f), localUp = right.cross(f).normalize();
        boolean tip = p.angle() == CenduVfx.TIP, basic = p.angle() == CenduVfx.BASIC;
        double size = p.radius() * (.83 + .55 * g.progress);
        double flash = Math.max(0, 1 - g.progress * 1.8);
        Vec3 front = center.subtract(f.scale(.035));
        g.frame(front, right, localUp, size, size, CENDU_IMPACT, frame, (tip ? 1 : .94) * (1 - .31 * g.progress));
        g.frame(front, right, localUp, size * 1.18, size * 1.11, CENDU_GLOW_BURST, frame,
                tip ? IVORY : WARM_LIGHT, .18 + (tip ? .78 : .57) * flash);
        if (flash > 0) g.frame(front, f, localUp, size * 1.12, size * .71, CENDU_EDGE, frame, flash * .91);
        if (!g.reduced) {
            if (tip) {
                double rim = size * (1.17 + .46 * g.progress);
                g.frame(front, right, localUp, rim, rim, CENDU_RIM, frame, .89 * (1 - .41 * g.progress));
                g.frame(front, right, localUp, rim * 1.12, rim * 1.12, CENDU_GLOW_RIM, frame,
                        TIDE_LIGHT, .44 + .23 * g.progress);
            }
            g.frame(front, right, localUp, size * 1.78, size * 1.54, CENDU_FLAKES, frame, .98);
            if (!basic) {
                for (int i = 0; i < (tip ? 11 : 5); i++) {
                    double angle = i * 2.39996;
                    Vec3 ray = right.scale(Math.cos(angle)).add(localUp.scale(Math.sin(angle)));
                    double travel = (.65 + .16 * (i % 3)) * g.progress;
                    Vec3 at = front.add(ray.scale(size * (.22 + travel))).subtract(f.scale(.13 * g.progress));
                    g.line(at, at.add(ray.scale(size * (.35 - .18 * g.progress))), f,
                            tip ? .039 : .029, i % 3 == 0 ? TEAL : i % 3 == 1 ? IVORY : COPPER,
                            .98 * (1 - .73 * g.progress));
                }
            }
        }
    }

    private static void refund(AbilityMeshBuilder g, AbilityVfxPayload p, int frame) {
        Vec3 center = p.from();
        double radius = p.radius() * (.64 + .64 * g.progress);
        g.frame(center, X, Z, radius, radius, CENDU_RIM, frame, .94);
        g.frame(center.add(0, .025, 0), X, Z, radius * 1.18, radius * 1.18, CENDU_GLOW_RIM, frame, TIDE_LIGHT, .70);
        if (!g.reduced) {
            g.frame(center.add(0, .08, 0), X, Z, radius * .80, radius * .80, CENDU_WAKE, frame, .54);
            g.frame(center.add(0, .09 + .22 * g.progress, 0), X, Z, radius * .91, radius * .91,
                    CENDU_FLAKES, frame, .68 * (1 - .36 * g.progress));
        }
    }

    private static void shield(AbilityMeshBuilder g, AbilityVfxPayload p, int frame) {
        Vec3 center = p.from().add(0, .065, 0);
        double radius = p.radius() * (1.23 + .28 * g.progress);
        g.frame(center, X, Z, radius, radius, CENDU_RIM, frame, .93);
        g.frame(center.add(0, .016, 0), X, Z, radius * 1.29, radius * 1.29, CENDU_GLOW_RIM, frame, TIDE_LIGHT, .63);
        g.ring(center.add(0, .024, 0), radius * .86, .036, TEAL, .93);
        if (!g.reduced) {
            for (int i = 0; i < 3; i++) {
                double a = i * Math.PI * 2 / 3 + g.progress * .53;
                Vec3 radial = new Vec3(Math.cos(a), 0, Math.sin(a));
                Vec3 panel = center.add(radial.scale(radius * .62)).add(0, .48 + .24 * g.progress, 0);
                g.frame(panel, side(radial), UP, .32, .59, CENDU_WAKE, frame, .65);
                g.frame(panel.add(radial.scale(.035)), side(radial), UP, .23, .45,
                        CENDU_FLAKES, frame, .64);
            }
        }
    }
}
