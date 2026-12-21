package com.myriad.character.skills.hanze;

import com.myriad.character.ability.AbilityMeshBuilder;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityMeshBuilder.*;

/** Crisp glacial crystal filigree, phase-locked perimeter sweeps, and tapered frost strokes. */
final class FrostInlay {
    static final int ICE = 0xF2FDFF;
    static final int CYAN = 0x5CE4FF;
    static final int SAPPHIRE = 0x247CE0;
    static final int PRISM = 0xB8D8FF;

    private FrostInlay() {}

    static void diamond(AbilityMeshBuilder b, Vec3 center, Vec3 axis, Vec3 across, double width, double alpha) {
        Vec3 left = center.subtract(across), right = center.add(across);
        Vec3 normal = axis.cross(across);
        if (normal.lengthSqr() < 1e-8) normal = UP;
        for (int sign = -1; sign <= 1; sign += 2) {
            Vec3 tip = center.add(axis.scale(sign));
            b.line(tip, left, normal, width, CYAN, alpha);
            b.line(tip, right, normal, width, CYAN, alpha);
        }
    }

    static void crystalNode(AbilityMeshBuilder b, Vec3 center, Vec3 axis, Vec3 across, double size, double alpha) {
        Vec3 x = axis.scale(size), y = across.scale(size * .52);
        if (!b.reduced) diamond(b, center, x, y, size * .11, alpha);
        double k = b.reduced ? 1.0 : .56;
        b.quad(center.add(x.scale(k)), center.add(y.scale(k)),
                center.subtract(x.scale(k)), center.subtract(y.scale(k)), ICE, alpha, 0);
    }

    /** Tapered snow-white core + glacier-cyan aura stroke aligned along a real flight or shatter vector. */
    static void stroke(AbilityMeshBuilder b, Vec3 start, Vec3 end, Vec3 across, double width, double alpha) {
        if (start.distanceToSqr(end) < 1e-7) return;
        Vec3 core = end.lerp(start, .20);
        Vec3 w = across.scale(width);
        if (!b.reduced) b.quad(start, core.add(w), end, core.subtract(w), CYAN, .44 * alpha, 0);
        b.quad(start, core.add(w.scale(.32)), end, core.subtract(w.scale(.32)), ICE, alpha, 0);
    }

    /** Open hexagonal frost-crystal perimeter with travelling white-cyan highlight sweeps (keeps center clear). */
    static void perimeterRim(AbilityMeshBuilder b, Vec3 at, double radius, double phase, double open) {
        int sectors = 6;
        int steps = b.reduced ? 4 : 8;
        double halfArc = (Math.PI / sectors) * .80 * (.18 + .82 * open);
        for (int i = 0; i < sectors; i++) {
            double mid = i * (Math.PI * 2 / sectors) + Math.PI / 6;
            for (int j = 0; j < steps; j++) {
                double a = mid + halfArc * (2.0 * j / steps - 1.0);
                double z = mid + halfArc * (2.0 * (j + 1) / steps - 1.0);
                double shine = b.reduced ? 0 : Math.pow(.5 + .5 * Math.cos(a + z - phase), 10);
                double w = .048 + .056 * shine;
                int color = blendRgb(CYAN, ICE, shine);
                band(b, at, a, z, radius - w, radius, 0, color, (.66 + .32 * shine) * open);
                if (b.reduced) continue;
                band(b, at, a, z, radius * .952, radius - w, 0, SAPPHIRE, (.18 + .20 * shine) * open);
                if (j >= 1 && j < steps - 1) {
                    band(b, at, a, z, radius * .892, radius * .902, .012, PRISM, .56 * open);
                }
            }
            if (b.reduced) continue;
            double nodeAngle = i * (Math.PI * 2 / sectors);
            Vec3 radial = new Vec3(Math.cos(nodeAngle), 0, Math.sin(nodeAngle));
            Vec3 tangent = side(radial);
            Vec3 gem = at.add(radial.scale(radius * .915)).add(0, .018, 0);
            double light = Math.pow(.5 + .5 * Math.cos(2 * nodeAngle - phase), 5);
            crystalNode(b, gem, radial, tangent, Math.clamp(radius * .042, .12, .32), open * (.68 + .30 * light));
        }
        if (b.reduced) return;
        // Twin phase-locked glacial glints gliding smoothly along the perimeter rim.
        for (int i = 0; i < 2; i++) {
            double head = phase * .5 + i * Math.PI;
            for (int j = 0; j < 10; j++) {
                double t = (j + .5) / 10.0;
                double a = head - .65 + j * .065;
                double r = radius * (.845 + .028 * t);
                double y = .028 + .08 * t * t;
                band(b, at, a, a + .065, r - .055 * t, r + .055 * t, y, CYAN, .28 * t * open);
                band(b, at, a, a + .065, r - .018 * t, r + .018 * t, y + .005, ICE, .92 * t * open);
            }
        }
    }

    /** Crisp ground-level warning rim with exact axial extent == radius (y stays strictly < 0.2). */
    static void warningRim(AbilityMeshBuilder b, Vec3 at, double radius, double phase, boolean expanded) {
        int steps = b.reduced ? 16 : 28;
        double thickness = expanded ? .17 : .12;
        double inner = Math.max(.2, radius - thickness);
        for (int i = 0; i < steps; i++) {
            double a = i * Math.PI * 2 / steps;
            double c = (i + 1) * Math.PI * 2 / steps;
            double shine = b.reduced ? 0 : Math.pow(.5 + .5 * Math.cos((a + c) * .5 - phase * 1.4), 6);
            int rgb = blendRgb(expanded ? PRISM : CYAN, ICE, shine);
            b.quad(circle(at, inner, a, 0), circle(at, inner, c, 0),
                    circle(at, radius, c, 0), circle(at, radius, a, 0), rgb, .74 + .22 * shine, 0);
        }
        if (expanded) {
            int ticks = b.reduced ? 4 : 8;
            double baseR = Math.max(.4, radius - 1.45);
            double tipR = Math.max(baseR + .2, radius - .12);
            for (int i = 0; i < ticks; i++) {
                double a = i * Math.PI * 2 / ticks + (b.reduced ? 0 : phase * .18);
                b.line(circle(at, baseR, a, .01), circle(at, tipR, a, .01), UP, .085, ICE, .92);
            }
        }
    }

    static void band(AbilityMeshBuilder b, Vec3 at, double a, double z, double inner, double outer,
                     double height, int color, double alpha) {
        b.quad(circle(at, inner, a, height), circle(at, inner, z, height),
                circle(at, outer, z, height), circle(at, outer, a, height), color, alpha, 0);
    }

    private static int blendRgb(int a, int b, double t) {
        double k = Math.clamp(t, 0.0, 1.0);
        int r = (int) Math.round(((a >> 16) & 0xFF) * (1 - k) + ((b >> 16) & 0xFF) * k);
        int g = (int) Math.round(((a >> 8) & 0xFF) * (1 - k) + ((b >> 8) & 0xFF) * k);
        int bl = (int) Math.round((a & 0xFF) * (1 - k) + (b & 0xFF) * k);
        return (r << 16) | (g << 8) | bl;
    }
}
