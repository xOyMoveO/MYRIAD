package com.myriad.character.skills.hanze;

import com.myriad.character.ability.AbilityMeshBuilder;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/**
 * Authored 3D-layered mesh geometry for Hanze's barriers (W Frost Wall & R-B Winter Bastion),
 * ground-hugging expiry melt, directional rectangular shatter zones, barrier collapse
 * boundaries, and Absolute Zero expanded 6.0b outer warning. Stays strictly within 192 quads.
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

    private static final int FOOT_HARD_EDGE = 0xF2FDFF;
    private static final int WALL_BODY_ICE = 0x5CE4FF;
    private static final int WALL_SEAM_EDGE = 0xBFF4FF;
    private static final int RECT_EDGE_COLOR = 0xDCF8FF;
    private static final int SNOW_MIST = 0xE6F8FF;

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
        int limit = maxQuads(p);
        var b = new AbilityMeshBuilder(p, age, reduced, limit);
        var sprites = new ArrayList<Quad>();
        var fx = new FrostLayers(sprites, b.fade, reduced, p.started(), age, reduced ? 32 : 120, limit);
        Vec3 at = p.from();
        Vec3 forward = horizontal(direction(at, p.to()));
        Vec3 right = new Vec3(-forward.z, 0, forward.x);
        double phase = FrostFlipbook.phase(p.started(), age);
        int angle = Math.round(p.angle());

        switch (p.kind()) {
            case WALL -> {
                if (angle == ANGLE_BASTION) {
                    bastionWall(b, fx, at, forward, phase);
                } else {
                    double halfW = Math.max(0.5, p.radius());
                    drawPanel(b, fx, at, forward, right, halfW, IceBarriers.WALL_HALF_DEPTH,
                            IceBarriers.WALL_HEIGHT, phase, true, true, false, false, 0, false);
                }
            }
            case BURST -> {
                if (angle == ANGLE_DISSIPATE) {
                    dissipateSnow(b, fx, at, forward, right, Math.max(0.8, p.radius()), phase);
                } else if (angle == ANGLE_BASTION_COLLAPSE || angle == ANGLE_WALL_COLLAPSE) {
                    collapse(b, fx, at, forward, right, angle == ANGLE_BASTION_COLLAPSE, phase);
                } else {
                    directionalRect(b, fx, at, forward, right, angle, phase);
                }
            }
            case SEAL -> {
                if (angle == ANGLE_EXPANDED_WARNING) {
                    expandedWarning(b, fx, at, Math.max(1.0, p.radius()), phase);
                }
            }
            default -> {}
        }

        var base = b.result();
        if (sprites.isEmpty()) return base;
        var merged = new ArrayList<Quad>(Math.min(limit, base.size() + sprites.size()));
        merged.addAll(base);
        int room = limit - merged.size();
        if (room > 0) {
            merged.addAll(room >= sprites.size() ? sprites : sprites.subList(0, room));
        }
        return List.copyOf(merged);
    }

    private static Vec3 horizontal(Vec3 v) {
        Vec3 flat = new Vec3(v.x, 0, v.z);
        return flat.lengthSqr() < 1e-6 ? Z : flat.normalize();
    }

    private static void bastionWall(AbilityMeshBuilder b, FrostLayers fx, Vec3 center, Vec3 forward, double phase) {
        List<IceBarriers.Segment> segments = IceBarriers.bastionSegments(center, forward);
        for (int i = 0; i < segments.size(); i++) {
            IceBarriers.Segment seg = segments.get(i);
            boolean leftOuter = (i == 0);
            boolean rightOuter = (i == segments.size() - 1);
            drawPanel(b, fx, seg.center(), seg.normal(), seg.right(), seg.halfWidth(),
                    seg.halfDepth(), seg.height(), phase + i * .55,
                    leftOuter, rightOuter, !leftOuter, !rightOuter, i * 2, true);
        }
    }

    private static void drawPanel(AbilityMeshBuilder b, FrostLayers fx, Vec3 center, Vec3 normal, Vec3 right,
                                  double halfW, double halfD, double height, double phase,
                                  boolean leftOuter, boolean rightOuter, boolean leftSeam, boolean rightSeam,
                                  int offset, boolean compact) {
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
        b.line(topBase.add(leftOff), topBase.add(rightOff), UP, 0.08, WALL_SEAM_EDGE, 0.90);

        if (!b.reduced) {
            Vec3 mid = center.add(0, height * 0.5, 0);
            // Layered translucent sculpted glacier-crystal curtains (front + back) with sweeping specular sheen.
            if (!compact && halfW >= 2.0) {
                // Two sculpted twin crystal bays across the 5-block Frost Wall for crisp HD close-up detail.
                for (int bay = -1; bay <= 1; bay += 2) {
                    Vec3 bayMid = mid.add(right.scale(bay * halfW * .50));
                    fx.veil(bayMid.add(frontOff), right, UP, halfW * .54, height * .50, .82, offset + (bay > 0 ? 3 : 0));
                    fx.veil(bayMid.add(backOff), right, UP, halfW * .54, height * .50, .78, offset + (bay > 0 ? 5 : 2));
                }
            } else {
                fx.veil(mid.add(frontOff), right, UP, halfW * 1.02, height * .50, .82, offset);
                fx.veil(mid.add(backOff), right, UP, halfW * 1.02, height * .50, .78, offset + 2);
            }
            if (leftOuter) {
                fx.veil(mid.add(leftOff), normal, UP, halfD * 1.02, height * .50, .74, offset + 1);
            }
            if (rightOuter) {
                fx.veil(mid.add(rightOff), normal, UP, halfD * 1.02, height * .50, .74, offset + 4);
            }
            // Flowing horizontal glacial frost stream sweeping across the crystal surface + drifting snow-diamonds.
            double ribbonY = height * (.36 + .24 * Math.sin(phase * .45 + offset));
            Vec3 leftAnchor = center.add(leftOff.scale(.92)).add(0, ribbonY, 0);
            Vec3 rightAnchor = center.add(rightOff.scale(.92)).add(0, ribbonY, 0);
            fx.stream(leftAnchor.add(frontOff.scale(1.06)), rightAnchor.add(frontOff.scale(1.06)), UP, .44, .68, offset);
            fx.plane(mid.add(frontOff.scale(1.08)), right, UP, halfW * .86, height * .42, HANZE_ANIM_MOTES, .64, offset + 3);
        }
    }

    /** Ground-hugging snow powder melt: strictly low Y (< 0.45), no core, no pillar, no shockwave ring. */
    private static void dissipateSnow(AbilityMeshBuilder b, FrostLayers fx, Vec3 at, Vec3 forward, Vec3 right,
                                      double halfSpan, double phase) {
        double p = b.progress;
        int puffs = b.reduced ? 3 : 5;
        for (int i = 0; i < puffs; i++) {
            double t = puffs == 1 ? 0 : (i / (double) (puffs - 1)) * 2.0 - 1.0;
            double sideDir = (i % 2 == 0) ? 1.0 : -1.0;
            double drift = 0.20 + 0.56 * p;
            Vec3 pos = at.add(right.scale(t * halfSpan * 0.80))
                    .add(forward.scale(sideDir * drift))
                    .add(0, 0.04 + 0.14 * p + (i % 3) * 0.02, 0);
            double rad = 0.34 + 0.18 * p;
            fx.orbit(pos, right, forward, phase * .2 + i, rad, HANZE_ANIM_AURORA, 0.50 * (1.0 - 0.65 * p), i);
        }
        if (!b.reduced) {
            for (int i = 0; i < 3; i++) {
                double t = (i - 1.0) * 0.68;
                Vec3 pos = at.add(right.scale(t * halfSpan))
                        .add(forward.scale((i == 1 ? 1 : -1) * (0.28 + 0.42 * p)))
                        .add(0, 0.08 + 0.12 * p, 0);
                fx.orbit(pos, right, forward, -phase * .25 + i, 0.28 + 0.12 * p, HANZE_ANIM_MOTES,
                        0.60 * (1.0 - 0.55 * p), i * 2);
            }
        }
    }

    // Exact outer collapse outline sampled from server IceBarriers.inCollapse predicate.
    private static final class Outlines {
        static final Vec3[] WALL = sample(IceBarriers.KindType.WALL);
        static final Vec3[] BASTION = sample(IceBarriers.KindType.BASTION);

        private static Vec3[] sample(IceBarriers.KindType kind) {
            Vec3 right = X.scale(-1);
            var panels = kind == IceBarriers.KindType.BASTION
                    ? IceBarriers.bastionSegments(Vec3.ZERO, Z)
                    : IceBarriers.wallSegments(Vec3.ZERO, Z, right);
            Vec3[] points = new Vec3[64];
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

    private static void collapse(AbilityMeshBuilder b, FrostLayers fx, Vec3 at, Vec3 forward, Vec3 right,
                                 boolean bastion, double phase) {
        Vec3[] outline = bastion ? Outlines.BASTION : Outlines.WALL;
        Vec3 previous = at.add(right.scale(outline[0].x));
        for (int i = 1; i <= outline.length; i++) {
            Vec3 local = outline[i % outline.length];
            Vec3 next = at.add(right.scale(local.x)).add(forward.scale(local.z));
            b.line(previous, next, UP, 0.12, FOOT_HARD_EDGE, 0.94);
            previous = next;
        }
        // Remaining 64 quads inside 192 budget showcase layered crystal shatter burst & radial fissure.
        double burstR = bastion ? 3.2 : 2.5;
        fx.impact(at.add(0, .55, 0), forward, burstR, b.progress, .94);
        if (!b.reduced) {
            fx.fissure(at.add(0, .03, 0), Math.min(3.6, burstR * 1.1), phase * .16, .84, b.progress);
        }
    }

    /** Directed rectangular shatter area (never a circle) matching actual hit OBB edges. */
    private static void directionalRect(AbilityMeshBuilder b, FrostLayers fx, Vec3 at, Vec3 dir, Vec3 right,
                                        int angle, double phase) {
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
        b.line(bl, br, UP, 0.09, WALL_SEAM_EDGE, 0.84);
        b.line(bl, fl, UP, 0.11, RECT_EDGE_COLOR, 0.92);
        b.line(br, fr, UP, 0.11, RECT_EDGE_COLOR, 0.92);
        b.line(fl, fr, UP, 0.15, FOOT_HARD_EDGE, 0.98);

        // Two advancing forward lane chevrons strictly inside the rectangle.
        double chevronTip = Math.min(front - 0.15, back + (front - back) * (0.45 + 0.45 * b.progress));
        double chevronTail = Math.max(back + 0.1, chevronTip - 1.35);
        Vec3 tip = base.add(dir.scale(chevronTip)).add(0, 0.02, 0);
        b.line(base.add(dir.scale(chevronTail)).add(right.scale(-halfW * 0.48)).add(0, 0.02, 0),
                tip, UP, 0.09, FOOT_HARD_EDGE, 0.90);
        b.line(base.add(dir.scale(chevronTail)).add(right.scale(halfW * 0.48)).add(0, 0.02, 0),
                tip, UP, 0.09, FOOT_HARD_EDGE, 0.90);

        if (!b.reduced) {
            int lanes = angle == ANGLE_WALL_LANCE_RECT ? 3 : 4;
            for (int i = 0; i < lanes; i++) {
                double frac = lanes == 1 ? 0 : (i / (double) (lanes - 1)) * 2.0 - 1.0;
                double lateral = frac * (halfW - 0.65);
                double segStart = back + 0.35 + (front - back - 1.9) * (0.18 + 0.54 * b.progress);
                double segEnd = Math.min(front - 0.25, segStart + 1.85);
                double liftY = 0.26 + (i % 2) * 0.14;
                Vec3 a = base.add(dir.scale(segStart)).add(right.scale(lateral)).add(0, liftY, 0);
                Vec3 z = base.add(dir.scale(segEnd)).add(right.scale(lateral)).add(0, liftY + 0.08, 0);
                fx.stream(a, z, right, 0.30, 0.92, i * 2);
                fx.stream(a, z, UP, 0.24, 0.62, i * 2 + 3);
            }
            // Scattered crystal motes & frost sparks clamped strictly inside [back, front] x [-halfW, halfW].
            for (int i = 0; i < 3; i++) {
                double lateral = (i - 1.0) * (halfW * 0.56);
                double dist = back + (front - back) * Math.clamp(0.32 + 0.20 * i + 0.22 * b.progress, 0.15, 0.86);
                Vec3 pos = base.add(dir.scale(dist)).add(right.scale(lateral)).add(0, 0.42, 0);
                fx.plane(pos, right, UP, 0.38, 0.34, HANZE_ANIM_MOTES, 0.86, i * 2);
            }
        }
    }

    /** Absolute Zero 6.0b expanded outer rim + rotating radial ticks + ground frost ring strictly inside radius. */
    private static void expandedWarning(AbilityMeshBuilder b, FrostLayers fx, Vec3 at, double radius, double phase) {
        FrostInlay.warningRim(b, at, radius, phase, true);
        if (!b.reduced) {
            // Keep rotated square radius <= 0.70*r so axial extent never exceeds exact radius 6.0b.
            fx.orbit(at.add(0, 0.014, 0), X, Z, phase * .22, radius * .69, HANZE_ANIM_RING, 0.62, 0);
            fx.orbit(at.add(0, 0.020, 0), X, Z, -phase * .32, radius * .66, HANZE_ANIM_AURORA, 0.54, 3);
            int dashSteps = 12;
            double midR = Math.max(0.5, radius - 0.55);
            for (int i = 0; i < dashSteps; i++) {
                double a = i * Math.PI * 2 / dashSteps;
                double c = a + Math.PI / dashSteps * 0.90;
                b.line(circle(at, midR, a, 0.01), circle(at, midR, c, 0.01), UP, 0.055, WALL_SEAM_EDGE, 0.70);
            }
        }
    }
}
