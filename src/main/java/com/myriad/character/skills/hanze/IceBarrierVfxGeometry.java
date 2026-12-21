package com.myriad.character.skills.hanze;

import com.myriad.character.ability.AbilityMeshBuilder;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
import java.util.List;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;
import static com.myriad.character.ability.FrostHerbLayers.*;

/**
 * Authored mesh geometry for Hanze's barriers, ground-hugging expiry melt,
 * directional rectangular shatter zones, and Absolute Zero expanded outer warning.
 */
public final class IceBarrierVfxGeometry {
    public static final int THEME = 6;
    public static final int ANGLE_WALL = 300;
    public static final int ANGLE_BASTION = 301;
    public static final int ANGLE_DISSIPATE = 305;
    public static final int ANGLE_WALL_LANCE_RECT = 310;
    public static final int ANGLE_BASTION_LANCE_RECT = 311;
    public static final int ANGLE_BASTION_COLLAPSE = 312;
    public static final int ANGLE_WALL_COLLAPSE = 313;
    public static final int ANGLE_EXPANDED_WARNING = 358;

    private static final int FOOT_HARD_EDGE = 0xF1FCFF;
    private static final int WALL_BODY_ICE = 0x63B9F5;
    private static final int WALL_SEAM_EDGE = 0xBFF4FF;
    private static final int RECT_EDGE_COLOR = 0xDCF8FF;
    private static final int EXPAND_WARN_OUTER = 0x9DEEFF;
    private static final int EXPAND_WARN_TICK = 0xFFFFFF;
    private static final int SNOW_MIST = 0xE6F7FF;

    private IceBarrierVfxGeometry() {}

    public static boolean persistent(AbilityVfxPayload p) {
        return p.theme() == THEME && (p.kind() == WALL || (p.kind() == SEAL && p.variant() == 4
                && (p.angle() == 359 || p.angle() == ANGLE_EXPANDED_WARNING)));
    }

    public static boolean handles(AbilityVfxPayload p) {
        if (p == null || p.theme() != THEME) return false;
        int angle = Math.round(p.angle());
        return switch (p.kind()) {
            case WALL -> angle == ANGLE_WALL || angle == ANGLE_BASTION || angle == 0;
            case BURST -> angle == ANGLE_DISSIPATE
                    || angle == ANGLE_WALL_LANCE_RECT
                    || angle == ANGLE_BASTION_LANCE_RECT
                    || angle == ANGLE_BASTION_COLLAPSE || angle == ANGLE_WALL_COLLAPSE;
            case SEAL -> angle == ANGLE_EXPANDED_WARNING;
            default -> false;
        };
    }

    public static List<Quad> build(AbilityVfxPayload p, float age, boolean reduced) {
        if (!handles(p) || !p.valid() || age < 0 || age >= p.life()) return List.of();
        var b = new AbilityMeshBuilder(p, age, reduced, maxQuads(p));
        Vec3 at = p.from();
        Vec3 forward = horizontal(direction(at, p.to()));
        Vec3 right = new Vec3(-forward.z, 0, forward.x);
        double clock = p.started() % 240 + age;
        int angle = Math.round(p.angle());

        switch (p.kind()) {
            case WALL -> {
                if (angle == ANGLE_BASTION) {
                    bastionWall(b, at, forward, clock);
                } else {
                    double halfW = Math.max(0.5, p.radius());
                    drawPanel(b, at, forward, right, halfW, IceBarriers.WALL_HALF_DEPTH,
                            IceBarriers.WALL_HEIGHT, clock, true, true, false, false);
                }
            }
            case BURST -> {
                if (angle == ANGLE_DISSIPATE) {
                    dissipateSnow(b, at, forward, right, Math.max(0.8, p.radius()), clock);
                } else if (angle == ANGLE_BASTION_COLLAPSE || angle == ANGLE_WALL_COLLAPSE) {
                    collapse(b, at, forward, right, angle == ANGLE_BASTION_COLLAPSE, clock);
                } else {
                    directionalRect(b, at, forward, right, angle, clock);
                }
            }
            case SEAL -> {
                if (angle == ANGLE_EXPANDED_WARNING) {
                    expandedWarning(b, at, Math.max(1.0, p.radius()), clock);
                }
            }
            default -> {}
        }
        return b.result();
    }

    private static Vec3 horizontal(Vec3 v) {
        Vec3 flat = new Vec3(v.x, 0, v.z);
        return flat.lengthSqr() < 1e-6 ? Z : flat.normalize();
    }

    private static void bastionWall(AbilityMeshBuilder b, Vec3 center, Vec3 forward, double clock) {
        List<IceBarriers.Segment> segments = IceBarriers.bastionSegments(center, forward);
        for (int i = 0; i < segments.size(); i++) {
            IceBarriers.Segment seg = segments.get(i);
            boolean leftOuter = (i == 0);
            boolean rightOuter = (i == segments.size() - 1);
            boolean leftSeam = !leftOuter;
            boolean rightSeam = !rightOuter;
            drawPanel(b, seg.center(), seg.normal(), seg.right(), seg.halfWidth(),
                    seg.halfDepth(), seg.height(), clock + i * 0.7,
                    leftOuter, rightOuter, leftSeam, rightSeam);
        }
    }

    private static void drawPanel(AbilityMeshBuilder b, Vec3 center, Vec3 normal, Vec3 right,
            double halfW, double halfD, double height, double clock,
            boolean leftOuter, boolean rightOuter, boolean leftSeam, boolean rightSeam) {
        double footY = 0.045;
        Vec3 base = center.add(0, footY, 0);
        Vec3 frontOff = normal.scale(halfD);
        Vec3 backOff = normal.scale(-halfD);
        Vec3 leftOff = right.scale(-halfW);
        Vec3 rightOff = right.scale(halfW);

        // Ground baseline hard edges (always kept even under reduced detail so ends/gaps stay crisp).
        b.line(base.add(leftOff).add(frontOff), base.add(rightOff).add(frontOff), UP, 0.10, FOOT_HARD_EDGE, 0.98);
        b.line(base.add(leftOff).add(backOff), base.add(rightOff).add(backOff), UP, 0.10, FOOT_HARD_EDGE, 0.98);
        b.line(base.add(leftOff).add(backOff), base.add(leftOff).add(frontOff), UP, 0.09,
                leftOuter ? FOOT_HARD_EDGE : WALL_SEAM_EDGE, 0.96);
        b.line(base.add(rightOff).add(backOff), base.add(rightOff).add(frontOff), UP, 0.09,
                rightOuter ? FOOT_HARD_EDGE : WALL_SEAM_EDGE, 0.96);

        // End / seam vertical columns rising cleanly from the ground baseline to exact wall height.
        Vec3 topBase = center.add(0, height, 0);
        b.line(base.add(leftOff), topBase.add(leftOff), normal, leftOuter ? 0.11 : 0.09,
                leftOuter ? FOOT_HARD_EDGE : leftSeam ? WALL_SEAM_EDGE : WALL_BODY_ICE, 0.95);
        b.line(base.add(rightOff), topBase.add(rightOff), normal, rightOuter ? 0.11 : 0.09,
                rightOuter ? FOOT_HARD_EDGE : rightSeam ? WALL_SEAM_EDGE : WALL_BODY_ICE, 0.95);

        // Top hard rim line.
        b.line(topBase.add(leftOff), topBase.add(rightOff), UP, 0.08, WALL_SEAM_EDGE, 0.88);

        if (!b.reduced) {
            Vec3 mid = center.add(0, height * 0.5, 0);
            b.frame(mid.add(frontOff), right, UP, halfW, height * 0.5, FROST_HD_PLATE, (int) (clock * 0.3), 0.72);
            b.frame(mid.add(backOff), right, UP, halfW, height * 0.5, FROST_HD_PLATE, (int) (clock * 0.3 + 1), 0.72);
            if (leftOuter) {
                b.frame(mid.add(leftOff), normal, UP, halfD, height * 0.5, FROST_HD_PLATE, (int) (clock * 0.25), 0.66);
            }
            if (rightOuter) {
                b.frame(mid.add(rightOff), normal, UP, halfD, height * 0.5, FROST_HD_PLATE, (int) (clock * 0.25 + 2), 0.66);
            }
            b.frame(mid.add(frontOff.scale(1.02)), right, UP, halfW * 0.82, height * 0.28,
                    FROST_HD_SHIVER, (int) (clock * 0.45), 0.46);
            b.line(center.add(leftOff).add(0, 1.0, 0), center.add(rightOff).add(0, 1.0, 0), normal, 0.04, WALL_BODY_ICE, 0.55);
            b.line(center.add(leftOff).add(0, 2.0, 0), center.add(rightOff).add(0, 2.0, 0), normal, 0.04, WALL_BODY_ICE, 0.55);
        }
    }

    /** Ground-hugging snow powder melt: strictly low Y, no core, no pillar, no shockwave ring. */
    private static void dissipateSnow(AbilityMeshBuilder b, Vec3 at, Vec3 forward, Vec3 right,
            double halfSpan, double clock) {
        double p = b.progress;
        int puffs = b.reduced ? 4 : 8;
        for (int i = 0; i < puffs; i++) {
            double t = puffs == 1 ? 0 : (i / (double) (puffs - 1)) * 2.0 - 1.0;
            double sideDir = (i % 2 == 0) ? 1.0 : -1.0;
            double drift = 0.22 + 0.58 * p;
            Vec3 pos = at.add(right.scale(t * halfSpan * 0.82))
                    .add(forward.scale(sideDir * drift))
                    .add(0, 0.04 + 0.14 * p + (i % 3) * 0.025, 0);
            b.frame(pos, right, forward, 0.28 + 0.12 * p, 0.22 + 0.10 * p,
                    FROST_HD_MIST, (int) (clock + i), SNOW_MIST, 0.52 * (1.0 - 0.55 * p));
        }
        if (!b.reduced) {
            for (int i = 0; i < 4; i++) {
                double t = (i / 3.0) * 2.0 - 1.0;
                Vec3 pos = at.add(right.scale(t * halfSpan * 0.7))
                        .add(forward.scale(((i % 2 == 0) ? -1 : 1) * (0.3 + 0.45 * p)))
                        .add(0, 0.06 + 0.10 * p, 0);
                b.frame(pos, right, UP, 0.14, 0.10, FROST_HD_SHARD, (int) (clock * 0.8 + i), SNOW_MIST, 0.55);
            }
        }
    }

    // Every expanded panel and the bastion rectangle contain the origin. Their union therefore
    // has one outer edge per ray. Sample the server predicate once in local coordinates.
    private static final class Outlines {
        static final Vec3[] WALL = sample(IceBarriers.KindType.WALL);
        static final Vec3[] BASTION = sample(IceBarriers.KindType.BASTION);

        private static Vec3[] sample(IceBarriers.KindType kind) {
            Vec3 right = X.scale(-1);
            var panels = kind == IceBarriers.KindType.BASTION
                    ? IceBarriers.bastionSegments(Vec3.ZERO, Z)
                    : IceBarriers.wallSegments(Vec3.ZERO, Z, right);
            Vec3[] points = new Vec3[80];
            for (int i = 0; i < points.length; i++) {
                double angle = i * Math.PI * 2 / points.length;
                Vec3 ray = right.scale(Math.cos(angle)).add(Z.scale(Math.sin(angle)));
                double low = 0, high = IceBarriers.collapseBound(kind);
                for (int step = 0; step < 14; step++) {
                    double mid = (low + high) * 0.5;
                    if (IceBarriers.inCollapse(kind, panels, Vec3.ZERO, Z, right, ray.scale(mid))) low = mid;
                    else high = mid;
                }
                points[i] = new Vec3(-ray.x * low, 0, ray.z * low);
            }
            return points;
        }
    }

    private static void collapse(AbilityMeshBuilder b, Vec3 at, Vec3 forward, Vec3 right, boolean bastion, double clock) {
        Vec3[] outline = bastion ? Outlines.BASTION : Outlines.WALL;
        Vec3 previous = at.add(right.scale(outline[0].x));
        for (int i = 1; i <= outline.length; i++) {
            Vec3 local = outline[i % outline.length];
            Vec3 next = at.add(right.scale(local.x)).add(forward.scale(local.z));
            b.line(previous, next, UP, 0.12, FOOT_HARD_EDGE, 0.94);
            previous = next;
        }
        if (!b.reduced) chips(b, at, IceBarriers.SHATTER_RADIUS, 0.8, FROST_HD_SHARD, clock, 6, 0.82);
    }

    /** Directed rectangular shatter area (never a circle) matching actual hit OBB edges. */
    private static void directionalRect(AbilityMeshBuilder b, Vec3 at, Vec3 dir, Vec3 right, int angle, double clock) {
        boolean bastion = angle == ANGLE_BASTION_LANCE_RECT;
        double back = -1.0;
        double front = bastion ? 7.5 : IceBarriers.LANCE_SHOTGUN_DEPTH;
        double halfW = (bastion ? IceBarriers.BASTION_BLAST_WIDTH : IceBarriers.LANCE_SHOTGUN_WIDTH) * 0.5;

        double y = 0.07;
        Vec3 base = at.add(0, y, 0);
        Vec3 bl = base.add(dir.scale(back)).add(right.scale(-halfW));
        Vec3 br = base.add(dir.scale(back)).add(right.scale(halfW));
        Vec3 fr = base.add(dir.scale(front)).add(right.scale(halfW));
        Vec3 fl = base.add(dir.scale(front)).add(right.scale(-halfW));

        // Exact rectangular border (leading front edge thickened to telegraph forward direction).
        b.line(bl, br, UP, 0.09, WALL_SEAM_EDGE, 0.82);
        b.line(bl, fl, UP, 0.11, RECT_EDGE_COLOR, 0.90);
        b.line(br, fr, UP, 0.11, RECT_EDGE_COLOR, 0.90);
        b.line(fl, fr, UP, 0.15, FOOT_HARD_EDGE, 0.96);

        // Two forward lane chevrons strictly inside the rectangle.
        double chevronTip = Math.min(front - 0.15, back + (front - back) * (0.45 + 0.45 * b.progress));
        double chevronTail = Math.max(back + 0.1, chevronTip - 1.35);
        Vec3 tip = base.add(dir.scale(chevronTip)).add(0, 0.02, 0);
        b.line(base.add(dir.scale(chevronTail)).add(right.scale(-halfW * 0.48)).add(0, 0.02, 0),
                tip, UP, 0.09, FOOT_HARD_EDGE, 0.88);
        b.line(base.add(dir.scale(chevronTail)).add(right.scale(halfW * 0.48)).add(0, 0.02, 0),
                tip, UP, 0.09, FOOT_HARD_EDGE, 0.88);

        if (!b.reduced) {
            int lanes = angle == ANGLE_WALL_LANCE_RECT ? 3 : 4;
            for (int i = 0; i < lanes; i++) {
                double frac = lanes == 1 ? 0 : (i / (double) (lanes - 1)) * 2.0 - 1.0;
                double lateral = frac * (halfW - 0.55);
                double segStart = back + 0.35 + (front - back - 1.6) * (0.2 + 0.55 * b.progress);
                double segEnd = Math.min(front - 0.15, segStart + 1.5);
                Vec3 a = base.add(dir.scale(segStart)).add(right.scale(lateral)).add(0, 0.25, 0);
                Vec3 z = base.add(dir.scale(segEnd)).add(right.scale(lateral)).add(0, 0.32, 0);
                ribbon(b, a, z, right, 0.22, FROST_HD_STREAM, clock + i, 0.78);
            }
            // Scattered forward ice shards clamped strictly inside [back, front] x [-halfW, halfW].
            for (int i = 0; i < 4; i++) {
                double lateral = ((i % 2 == 0 ? -1 : 1) * (0.3 + 0.45 * ((i / 2) + 0.5) / 2.0)) * halfW;
                double dist = back + (front - back) * Math.clamp(0.28 + 0.16 * i + 0.25 * b.progress, 0.1, 0.92);
                Vec3 shardPos = base.add(dir.scale(dist)).add(right.scale(lateral)).add(0, 0.36, 0);
                b.frame(shardPos, right, UP, 0.24, 0.28, FROST_HD_SHARD, (int) (clock + i * 1.3), 0.85);
            }
        }
    }

    /** Absolute Zero 6.0b expanded outer rim + outward radial ticks from base 4.5b circle. */
    private static void expandedWarning(AbilityMeshBuilder b, Vec3 at, double radius, double clock) {
        int steps = b.reduced ? 16 : 28;
        double outer = radius;
        double inner = Math.max(0.5, radius - 0.18);
        for (int i = 0; i < steps; i++) {
            double a = i * Math.PI * 2 / steps;
            double c = (i + 1) * Math.PI * 2 / steps;
            b.quad(circle(at, inner, a, 0), circle(at, inner, c, 0),
                    circle(at, outer, c, 0), circle(at, outer, a, 0), EXPAND_WARN_OUTER, 0.92, 0);
        }

        int ticks = b.reduced ? 4 : 8;
        double baseR = Math.max(0.4, radius - 1.45);
        double tipR = Math.max(baseR + 0.2, radius - 0.12);
        for (int i = 0; i < ticks; i++) {
            double a = i * Math.PI * 2 / ticks + (b.reduced ? 0 : clock * 0.015);
            b.line(circle(at, baseR, a, 0.01), circle(at, tipR, a, 0.01), UP, 0.085, EXPAND_WARN_TICK, 0.90);
        }

        if (!b.reduced) {
            rim(b, at.add(0, 0.015, 0), radius, FROST_HD_RIM, clock * 0.32, 0.62);
            int dashSteps = 16;
            double midR = Math.max(0.5, radius - 0.55);
            for (int i = 0; i < dashSteps; i++) {
                double a = i * Math.PI * 2 / dashSteps;
                double c = a + Math.PI / dashSteps * 0.95;
                b.line(circle(at, midR, a, 0.01), circle(at, midR, c, 0.01), UP, 0.055, WALL_SEAM_EDGE, 0.68);
            }
        }
    }
}
