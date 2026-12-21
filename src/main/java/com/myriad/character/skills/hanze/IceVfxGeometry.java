package com.myriad.character.skills.hanze;

import com.myriad.character.ability.AbilityMeshBuilder;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.ability.FrostHerbModels;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/**
 * Hanze's 3D-layered HD animated frost VFX: combines closed 3D projectile/spike models
 * with multi-plane interpolated 4x2 flipbooks, additive glacial aurora/motes, and
 * phase-continuous frost filigree while preserving every combat readability contract.
 */
public final class IceVfxGeometry {
    /** Distinct angle markers carried on existing theme=6 payloads. */
    public static final int ANGLE_STACK_BASE = 200;
    public static final int ANGLE_ROOT_SHACKLE = 210;
    public static final int ANGLE_BRITTLE_CRACK = 211;
    public static final int ANGLE_FREEZE_SNAP_STACK = 212;
    public static final int ANGLE_FREEZE_DIRECT = 213;
    public static final int ANGLE_HEAVY_ICICLE = 220;

    private IceVfxGeometry() {}

    public static boolean usesSpikeModel(AbilityVfxPayload p) {
        return p.theme() == 6 && p.kind() == PILLAR && (p.variant() == 4 || p.variant() == 6);
    }

    public static List<Quad> build(AbilityVfxPayload p, float age, boolean reduced) {
        if (IceBarrierVfxGeometry.handles(p)) return IceBarrierVfxGeometry.build(p, age, reduced);
        int limit = maxQuads(p);
        var b = new AbilityMeshBuilder(p, age, reduced, limit);
        var out = new ArrayList<Quad>();
        Vec3 at = p.from(), end = p.to(), forward = direction(at, end), side = side(forward);
        double phase = FrostFlipbook.phase(p.started(), age);
        double spinClock = Math.floorMod(p.started(), 8000L) + (double) age;
        double r = p.kind() == TRAIL && p.angle() == 270 ? p.radius() : Math.max(.25, p.radius());
        int spriteCap = reduced ? 64 : Math.min(260, limit);
        var fx = new FrostLayers(out, b.fade, reduced, p.started(), age, spriteCap, limit);

        switch (p.kind()) {
            case FLIGHT -> flight(b, fx, p, at, end, forward, side, phase, spinClock);
            case TRAIL, BEAM -> trailOrBeam(b, fx, p, at, end, forward, side, r, phase);
            case SEAL -> seal(b, fx, p, at, r, phase);
            case SHIELD -> shield(b, fx, p.variant(), at, r, phase);
            case PILLAR -> eruption(b, fx, p, at, end, phase);
            case CHARGE -> charge(b, fx, at, forward, r, phase);
            case BURST -> impact(b, fx, p, at, forward, r, phase);
            case ARC -> {
                if (p.angle() > 0 && p.angle() < 180) {
                    sectorArc(b, fx, p, at, end, r, phase);
                } else {
                    Vec3 brace = at.add(forward.scale(.36));
                    fx.wake(brace.subtract(forward.scale(r * .38)), brace.add(forward.scale(r * .62)), r * .24, phase, .94);
                    fx.halo(brace.add(forward.scale(r * .20)), forward, r * .52, phase * .55, .76, 1);
                    if (!reduced) {
                        FrostInlay.stroke(b, brace.subtract(forward.scale(r * .25)), brace.add(forward.scale(r * .68)),
                                side, .11, .92);
                        fx.motes(brace.add(forward.scale(r * .25)), r * .48, r * .36, phase, .84, 3);
                    }
                }
            }
            default -> {
                fx.frostSeal(at.add(0, .03, 0), r, phase, .88);
                fx.motes(at.add(0, .42, 0), r * .72, .46, phase, .82, 0);
            }
        }
        return combine(b, out, limit);
    }

    private static List<Quad> combine(AbilityMeshBuilder b, List<Quad> sprites, int limit) {
        var base = b.result();
        if (sprites.isEmpty()) return base;
        if (base.isEmpty()) return sprites.size() <= limit ? List.copyOf(sprites) : List.copyOf(sprites.subList(0, limit));
        var merged = new ArrayList<Quad>(Math.min(limit, base.size() + sprites.size()));
        merged.addAll(base);
        int room = limit - merged.size();
        if (room > 0) {
            merged.addAll(room >= sprites.size() ? sprites : sprites.subList(0, room));
        }
        return List.copyOf(merged);
    }

    private static void flight(AbilityMeshBuilder b, FrostLayers fx, AbilityVfxPayload p, Vec3 at, Vec3 end,
                               Vec3 forward, Vec3 side, double phase, double spinClock) {
        if (at.distanceToSqr(end) < 1e-8) return;
        Vec3 head = at.lerp(end, Math.clamp(b.age, 0, 1));
        boolean pearl = p.variant() == 0;
        boolean lance = p.variant() == 5;
        boolean heavyIcicle = p.variant() == 2 && Math.round(p.angle()) == ANGLE_HEAVY_ICICLE;

        // 1. Authoritative 3D projectile body (51 / 66 / 78 cuboids).
        FrostHerbModels.frost(b, head, forward, p.variant(), spinClock);

        double size = pearl ? .76 : lance ? 1.44 : heavyIcicle ? 1.54 : 1.05;
        Vec3 rear = head.subtract(forward.scale((lance ? .74 : heavyIcicle ? .46 : .30) * size));
        Vec3 tail = rear.subtract(forward.scale((lance ? 1.48 : heavyIcicle ? 1.24 : 1.12) * size));

        // 2. Multi-plane crossed HD animated glacial comet wake.
        fx.wake(tail, head.subtract(forward.scale(.08 * size)), (lance ? .28 : heavyIcicle ? .32 : .22) * size, phase, .98);

        // 3. Crisp tapered snow-white spear core line + staggered 3D frost-aurora halos.
        if (!b.reduced) {
            FrostInlay.stroke(b, tail, head.subtract(forward.scale(.08 * size)), side,
                    (lance ? .13 : heavyIcicle ? .12 : .075) * size, .92);
        }
        if (heavyIcicle) {
            // Heavy 3rd icicle reads unmistakably larger & brighter than shots 1-2.
            fx.halo(head.subtract(forward.scale(.16)), forward, .58, phase * .9, .92, 0);
            if (!b.reduced) {
                Vec3 u = side.cross(forward).normalize();
                fx.orbit(head.subtract(forward.scale(.32)), side, u, -phase * .55, .44, HANZE_ANIM_RING, .76, 2);
                fx.motes(rear, .46, .42, phase * 1.1, .90, 1);
            }
        } else if (lance) {
            fx.halo(head.subtract(forward.scale(.24)), forward, .56, phase * .75, .90, 0);
            if (!b.reduced) {
                Vec3 u = side.cross(forward).normalize();
                fx.orbit(rear, side, u, -phase * .45, .42, HANZE_ANIM_RING, .72, 4);
                fx.motes(tail.lerp(rear, .5), .48, .44, phase, .86, 2);
            }
        } else {
            if (!b.reduced) {
                fx.halo(head.subtract(forward.scale(.14)), forward, pearl ? .24 : .32, phase * .8, .66, 3);
                fx.motes(rear, pearl ? .22 : .28, pearl ? .22 : .28, phase, .74, 5);
            }
        }
    }

    private static void trailOrBeam(AbilityMeshBuilder b, FrostLayers fx, AbilityVfxPayload p, Vec3 at, Vec3 end,
                                    Vec3 forward, Vec3 side, double r, double phase) {
        if (at.distanceToSqr(end) < 1e-8) return;
        Vec3 up = side.cross(forward).normalize();
        double width = Math.max(.14, r * 1.45);
        fx.stream(at, end, side, width, .86, 0);
        if (!b.reduced) {
            fx.stream(at.add(up.scale(.025)), end.add(up.scale(.025)), up, width * .85, .64, 3);
            FrostInlay.stroke(b, at, end, side, Math.max(.055, r * .48), .88);
        }
        // Distinct secondary additive layer ensures wakeForFlight always has >=2 materials & zero model faces.
        Vec3 mid = at.lerp(end, .55);
        fx.halo(mid, forward, Math.max(.20, r * 1.55), phase * .7, .58, 2);
        if (!b.reduced) {
            fx.motes(mid, Math.max(.24, r * 1.65), Math.max(.24, r * 1.65), phase, .72, 4);
        }
    }

    private static void seal(AbilityMeshBuilder b, FrostLayers fx, AbilityVfxPayload p, Vec3 at, double r, double phase) {
        if (Math.round(p.angle()) == ANGLE_ROOT_SHACKLE) {
            rootShackle(b, fx, at, r, phase);
            return;
        }
        boolean warning = p.angle() == 359;
        if (warning) {
            // Exact axial outer radius == r (maxAbsX == r ±0.001) and strictly ground-hugging (y < 0.2).
            FrostInlay.warningRim(b, at, r, phase, false);
            fx.orbit(at.add(0, .012, 0), X, Z, phase * .22, r * .69, HANZE_ANIM_RING, .72, 0);
            if (!b.reduced) {
                fx.orbit(at.add(0, .018, 0), X, Z, -phase * .32, r * .64, HANZE_ANIM_AURORA, .48, 2);
                fx.fissure(at.add(0, .008, 0), r * .58, phase * .10, .42, -1);
            }
            return;
        }
        if (p.variant() == 1) {
            fx.frostSeal(at.add(0, .025, 0), r * .92, phase, .74);
            fx.motes(at.add(0, .38, 0), r * .85, .42, phase, .78, 1);
            return;
        }
        if (p.variant() == 2) {
            fx.fissure(at.add(0, .02, 0), r * .95, phase * .15, .86, b.progress);
            fx.orbit(at.add(0, .04, 0), X, Z, phase * .4, r * .92, HANZE_ANIM_AURORA, .74, 0);
            fx.motes(at.add(0, .35, 0), r * .82, .38, phase, .80, 2);
            return;
        }
        double open = p.life() > 25 ? Math.min(1.0, .65 + b.age * .12) : .78 + b.progress * .22;
        if (p.variant() == 6) {
            // R-A Frozen Expanse 7b blizzard arena: align painted frost-rune ring & aurora right onto the 7b perimeter.
            double rimR = r * open;
            FrostInlay.perimeterRim(b, at.add(0, .02, 0), rimR, phase, open);
            // Compensate for the 14px+ transparent atlas gutter (170/192) so the painted crystal ring hugs exact rimR.
            fx.orbit(at.add(0, .016, 0), X, Z, phase * .14, rimR * 1.08, HANZE_ANIM_RING, .66, 0);
            if (!b.reduced) {
                fx.orbit(at.add(0, .065, 0), X, Z, -phase * .28, rimR * 1.05, HANZE_ANIM_AURORA, .62, 2);
                fx.orbit(at.add(0, .42, 0), X, Z, phase * .22, rimR * 1.02, HANZE_ANIM_AURORA, .36, 5);
                int stations = 6;
                for (int i = 0; i < stations; i++) {
                    double a = i * (Math.PI * 2 / stations) + phase * .10;
                    double bob = .85 + .45 * Math.sin(phase * .55 + i * 1.2);
                    Vec3 edge = circle(at, rimR * .88, a, bob);
                    fx.motes(edge, 1.45, 1.15, phase + i * 1.1, .82, i);
                }
            } else {
                fx.motes(at.add(0, .65, 0), rimR * .72, .65, phase, .60, 0);
            }
            return;
        }
        if (p.variant() == 7) {
            // R-B Winter Bastion activation freeze zone: sculpted radial crystal crests + glowing perimeter.
            double rimR = r * open;
            FrostInlay.perimeterRim(b, at.add(0, .02, 0), rimR, phase, open);
            fx.frostSeal(at.add(0, .03, 0), rimR * .90, phase, .84);
            int count = b.reduced ? 4 : 6;
            for (int i = 0; i < count; i++) {
                double a = i * (Math.PI * 2 / count) + .26;
                Vec3 across = new Vec3(-Math.sin(a), 0, Math.cos(a));
                Vec3 foot = circle(at, r * (.52 + .38 * b.progress), a, .34);
                fx.veil(foot, across, UP, .40 + r * .03, .46, .78, i);
            }
            if (!b.reduced) {
                fx.motes(at.add(0, .55, 0), rimR * .75, .55, phase, .82, 3);
            }
            return;
        }
        // W Frost Wall cast seal & E-A Absolute Zero detonation seal.
        FrostInlay.perimeterRim(b, at.add(0, .02, 0), r * open, phase, open);
        fx.frostSeal(at.add(0, .03, 0), r * open * .94, phase, .88);
        fx.fissure(at.add(0, .012, 0), r * open * .88, phase * .12, .74, b.progress);
        if (!b.reduced) {
            fx.motes(at.add(0, .48, 0), r * .72, .48, phase, .78, 1);
        }
    }

    /** Ankle-level crystalline ice cuff strictly tied to real root (g1_root > 0); kept below y = 0.40. */
    private static void rootShackle(AbilityMeshBuilder b, FrostLayers fx, Vec3 at, double r, double phase) {
        double cuffR = Math.clamp(r, .40, .56);
        fx.fissure(at.add(0, .035, 0), cuffR * 1.05, phase * .12, .92, -1);
        fx.orbit(at.add(0, .065, 0), X, Z, phase * .35, cuffR * .98, HANZE_ANIM_AURORA, .76, 1);
        int clamps = b.reduced ? 3 : 4;
        for (int i = 0; i < clamps; i++) {
            double a = i * (Math.PI * 2 / clamps) + Math.PI * .25;
            Vec3 radial = new Vec3(Math.cos(a), 0, Math.sin(a));
            Vec3 tangent = new Vec3(-Math.sin(a), 0, Math.cos(a));
            Vec3 cuff = circle(at, cuffR * .90, a, .19);
            Vec3 tilt = UP.subtract(radial.scale(.24)).normalize();
            // Center at 0.19 with half-height 0.14 -> top stays <= 0.34 < 0.40.
            fx.veil(cuff, tangent, tilt, .21, .14, .92, i * 2);
        }
    }

    /**
     * Horizontal 60deg / 6b fan sector shotgun (E-B Brittle crit behind-target cone).
     * Every vertex with len > 0.4 stays strictly inside the forward cone (<= 33deg < 36deg),
     * and outer reach spans ~6.0b.
     */
    private static void sectorArc(AbilityMeshBuilder b, FrostLayers fx, AbilityVfxPayload p,
                                  Vec3 at, Vec3 end, double r, double phase) {
        Vec3 flat = end.subtract(at).multiply(1, 0, 1);
        Vec3 heading = flat.lengthSqr() < 1e-8 ? Z : flat.normalize();
        double halfRad = Math.toRadians(p.angle() * 0.5);
        double baseYaw = Math.atan2(heading.z, heading.x);
        Vec3 leftDir = new Vec3(Math.cos(baseYaw - halfRad), 0, Math.sin(baseYaw - halfRad));
        Vec3 rightDir = new Vec3(Math.cos(baseYaw + halfRad), 0, Math.sin(baseYaw + halfRad));
        Vec3 ground = new Vec3(at.x, at.y, at.z);

        // Two razor-sharp side boundary beams defining the exact 60deg angular cone.
        FrostInlay.stroke(b, ground.add(leftDir.scale(.22)), ground.add(leftDir.scale(r)),
                new Vec3(-leftDir.z, 0, leftDir.x), .14, .96);
        FrostInlay.stroke(b, ground.add(rightDir.scale(.22)), ground.add(rightDir.scale(r)),
                new Vec3(-rightDir.z, 0, rightDir.x), .14, .96);

        int segs = b.reduced ? 5 : 7;
        double safeHalf = halfRad * .92;
        double waveR = r * (.28 + .68 * b.progress);
        for (int i = 0; i < segs; i++) {
            double a0 = baseYaw - safeHalf + (2 * safeHalf) * i / segs;
            double a1 = baseYaw - safeHalf + (2 * safeHalf) * (i + 1) / segs;
            Vec3 o0 = ground.add(Math.cos(a0) * (r * .97), .02, Math.sin(a0) * (r * .97));
            Vec3 o1 = ground.add(Math.cos(a1) * (r * .97), .02, Math.sin(a1) * (r * .97));
            b.line(o0, o1, UP, .11, FrostInlay.CYAN, .88);
            Vec3 w0 = ground.add(Math.cos(a0) * waveR, .08, Math.sin(a0) * waveR);
            Vec3 w1 = ground.add(Math.cos(a1) * waveR, .08, Math.sin(a1) * waveR);
            fx.stream(w0, w1, UP, .24, .90, i);
        }

        // Staggered 3D radial frost-spear rays & crystal motes strictly inside the cone interior.
        int rays = b.reduced ? 3 : 5;
        double innerHalf = halfRad * .78;
        for (int i = 0; i < rays; i++) {
            double frac = rays == 1 ? .5 : i / (double) (rays - 1);
            double a = baseYaw - innerHalf + (2 * innerHalf) * frac;
            Vec3 dir = new Vec3(Math.cos(a), 0, Math.sin(a));
            Vec3 perp = new Vec3(-dir.z, 0, dir.x);
            double startD = r * (.16 + .20 * b.progress);
            double endD = r * (.56 + .40 * b.progress);
            double liftY = .08 + (i % 2) * .16;
            fx.stream(ground.add(dir.scale(startD)).add(0, liftY, 0),
                    ground.add(dir.scale(endD)).add(0, liftY + .06, 0), perp, .22, .92, i * 2);
            if (!b.reduced) {
                Vec3 moteAt = ground.add(dir.scale(r * (.44 + .42 * b.progress))).add(0, .26 + (i % 2) * .14, 0);
                fx.plane(moteAt, dir, UP, .26, .24, HANZE_ANIM_MOTES, .86, i);
            }
        }
    }

    /** Smooth curved protective frost shell (P-B v=1, W v=3, U-B v=7), outside brittle cracks & below health bar. */
    private static void shield(AbilityMeshBuilder b, FrostLayers fx, int variant, Vec3 at, double r, double phase) {
        double shellR = Math.max(.70, r + .22);
        double bandY = variant == 1 ? .66 : .74;
        fx.orbit(at.add(0, bandY, 0), X, Z, phase * .22, shellR, HANZE_ANIM_RING, variant == 1 ? .64 : .78, 0);
        if (!b.reduced) {
            fx.orbit(at.add(0, bandY + .06, 0), X, Z, -phase * .36, shellR * 1.03, HANZE_ANIM_AURORA,
                    variant == 1 ? .52 : .68, 2);
        }
        int count = b.reduced ? 3 : variant == 7 ? 6 : 4;
        for (int i = 0; i < count; i++) {
            double a = i * (2 * Math.PI / count) + phase * .28;
            Vec3 tangent = new Vec3(-Math.sin(a), 0, Math.cos(a));
            double halfH = variant == 7 ? .48 : variant == 1 ? .34 : .44;
            double halfW = variant == 7 ? .36 : variant == 1 ? .28 : .32;
            double centerY = variant == 1 ? .82 : variant == 7 ? .92 : .86;
            // Max Y = 0.92 + 0.48 = 1.40 <= 1.55 (never occludes overhead health bar).
            Vec3 center = circle(at, shellR, a, centerY);
            fx.veil(center, tangent, UP, halfW, halfH, variant == 1 ? .76 : .88, i * 2);
        }
        if (!b.reduced) {
            fx.motes(at.add(0, .92, 0), shellR * .92, .44, phase * .6, .70, 3);
        }
    }

    private static void eruption(AbilityMeshBuilder b, FrostLayers fx, AbilityVfxPayload p,
                                 Vec3 at, Vec3 end, double phase) {
        double h = Math.max(.6, at.distanceTo(end));
        if (usesSpikeModel(p)) {
            boolean expanse = p.variant() == 6;
            Vec3 flat = end.subtract(at).multiply(1, 0, 1);
            Vec3 heading = flat.lengthSqr() < 1E-8 ? Z : flat.normalize();
            h = Math.max(.6, end.y - at.y);
            // 1. Authoritative 3D Blockbench ice-spike cluster (60 or 76 cuboids).
            FrostHerbModels.spikes(b, at, heading, h, expanse);
            // 2. Staged cracking ground frost web + glowing glacial rune ring.
            double baseR = expanse ? 1.92 : 1.56;
            fx.fissure(at.add(0, .025, 0), baseR, phase * .12, .94, b.progress);
            fx.orbit(at.add(0, .045, 0), X, Z, phase * .25, baseR * .92, HANZE_ANIM_RING, .72, 1);
            // 3. Climbing additive aurora collar + crisp crystal eruption burst + swirling snow motes.
            double climbY = .25 + h * (.22 + .45 * b.progress);
            fx.orbit(at.add(0, climbY, 0), X, Z, -phase * .45, baseR * (.68 - .18 * b.progress), HANZE_ANIM_AURORA, .78, 3);
            if (!b.reduced) {
                fx.impact(at.add(0, .55, 0), heading, expanse ? 1.35 : 1.15, b.progress, .86);
                fx.motes(at.add(0, h * .48, 0), baseR * .78, h * .46, phase, .86, 2);
            }
            return;
        }
        if (p.variant() == 0) {
            fx.fissure(at.add(0, .04, 0), .88, phase * .18, .90, b.progress);
            fx.veil(at.add(0, .46, 0), X, UP, .46, .52, .88, 0);
            if (!b.reduced) {
                fx.veil(at.add(0, .48, 0), Z, UP, .44, .50, .78, 3);
                fx.impact(at.add(0, .42, 0), Z, .72, b.progress, .88);
            }
            fx.motes(at.add(0, .52, 0), .68, .50, phase, .84, 1);
            return;
        }
        // Shatter pillars (FrostShatter & IceBarriers shatter columns): towering 3D crystal spires + frost jets + burst.
        double groundR = Math.min(1.65, Math.max(.85, h * .46));
        fx.fissure(at.add(0, .03, 0), groundR, phase * .15, .94, b.progress);
        fx.orbit(at.add(0, .06, 0), X, Z, phase * .30, groundR * .92, HANZE_ANIM_AURORA, .80, 0);
        double rise = .32 + .68 * (1.0 - Math.pow(1.0 - Math.min(1.0, b.progress * 2.2), 3));
        double spireH = h * .52 * rise;
        fx.veil(at.add(0, spireH, 0), X, UP, .52, spireH, .92, 0);
        if (!b.reduced) {
            fx.veil(at.add(0, spireH * .96, 0), Z, UP, .48, spireH * .94, .82, 4);
            fx.stream(at.add(0, .12, 0), at.add(0, h * rise, 0), X, .42, .86, 1);
            fx.stream(at.add(0, .12, 0), at.add(0, h * rise, 0), Z, .36, .70, 5);
            fx.impact(at.add(0, h * .38, 0), Z, Math.min(1.45, h * .52), b.progress, .90);
        }
        fx.motes(at.add(0, h * .50, 0), groundR * .85, h * .46, phase, .88, 2);
    }

    private static void charge(AbilityMeshBuilder b, FrostLayers fx, Vec3 at, Vec3 forward, double r, double phase) {
        fx.fissure(at.add(0, .025, 0), r, phase * .16, .88, -1);
        fx.frostSeal(at.add(0, .045, 0), r * .92, phase, .84);
        fx.veil(at.add(0, .38, 0), side(forward), UP, .38, .42, .80, 0);
        fx.motes(at.add(0, .48, 0), r * .82, .48, phase, .84, 2);
    }

    private static void impact(AbilityMeshBuilder b, FrostLayers fx, AbilityVfxPayload p,
                               Vec3 at, Vec3 forward, double r, double phase) {
        int code = Math.round(p.angle());
        if (code == ANGLE_BRITTLE_CRACK) {
            // Jagged diagonal torso fracture arcs strictly within y=[0.46..1.46], radial<=0.48 (distinct from shields).
            int cracks = b.reduced ? 3 : 4;
            for (int i = 0; i < cracks; i++) {
                double a = i * (2 * Math.PI / cracks) + .42 + phase * .14;
                Vec3 tangent = new Vec3(-Math.sin(a), 0, Math.cos(a));
                Vec3 radial = new Vec3(Math.cos(a), 0, Math.sin(a));
                Vec3 tilt = UP.scale(.76).add(tangent.scale(i % 2 == 0 ? .65 : -.65)).normalize();
                Vec3 pos = circle(at, .40, a, .88 + (i % 2) * .16);
                fx.plane(pos, tilt, radial, .28, .12, HANZE_ANIM_FISSURE, .96, i * 2);
                if (!b.reduced) {
                    FrostInlay.stroke(b, pos.subtract(tilt.scale(.20)), pos.add(tilt.scale(.20)),
                            tangent, .055, .94);
                }
            }
            if (!b.reduced) {
                fx.plane(at.add(0, .96, 0), X, UP, .38, .36, HANZE_ANIM_MOTES, .76, 2);
            }
            return;
        }
        if (code == ANGLE_FREEZE_SNAP_STACK) {
            // 3-stack Freeze Snap: inward-contracting aurora collar + crisp torso shatter flash.
            double snapR = Math.max(.28, r * (1.28 - .58 * b.progress));
            fx.orbit(at.add(0, .74, 0), X, Z, phase * .6, snapR, HANZE_ANIM_AURORA, .94, 0);
            fx.impact(at.add(0, .78, 0), forward, Math.max(.55, r * 1.05), b.progress, .94);
            return;
        }
        if (code == ANGLE_FREEZE_DIRECT) {
            // Direct Freeze (E-A / U-B): radial ground crystal ring + fissure + vertical frost lance flash (maxRelY <= 1.75).
            double spread = r * (.54 + .62 * b.progress);
            fx.orbit(at.add(0, .08, 0), X, Z, phase * .35, spread, HANZE_ANIM_RING, .95, 0);
            fx.fissure(at.add(0, .12, 0), spread * .86, phase * .2, .92, b.progress);
            fx.stream(at.add(0, .18, 0), at.add(0, 1.48, 0), X, .24, .92, 0);
            if (!b.reduced) {
                fx.stream(at.add(0, .18, 0), at.add(0, 1.48, 0), Z, .24, .82, 3);
                fx.impact(at.add(0, .82, 0), forward, Math.min(.72, r * 1.15), b.progress, .90);
            }
            return;
        }
        if (code >= ANGLE_STACK_BASE + 1 && code <= ANGLE_STACK_BASE + 3) {
            // 1-2 Frost stacks: crisp orbiting crystal pips & twinkling glints below head (maxRelY < 1.1).
            int count = code - ANGLE_STACK_BASE;
            for (int i = 0; i < count; i++) {
                double a = i * (Math.PI * 2 / count) + phase * .75;
                Vec3 point = circle(at, .38, a, .68);
                Vec3 tangent = new Vec3(-Math.sin(a), 0, Math.cos(a));
                FrostInlay.crystalNode(b, point, UP, tangent, .13, .96);
                fx.plane(point, tangent, UP, .18, .18, HANZE_ANIM_MOTES, .92, i * 3);
            }
            return;
        }

        // General impact / AoE shatter / E-A Absolute Zero / R-A Frozen Expanse final detonation.
        double reach = r * (.66 + .28 * b.progress);
        if (p.variant() == 4 || p.variant() == 6 || p.variant() == 7 || r >= 3.0) {
            fx.fissure(at.add(0, .03, 0), reach, phase * .18, .94, b.progress);
            fx.frostSeal(at.add(0, .06, 0), reach * 1.04, phase * .35, .90);
            fx.impact(at.add(0, Math.min(1.15, .36 + r * .14), 0), forward, Math.min(3.2, .75 + r * .46), b.progress, .96);
            if (!b.reduced && r >= 3.5) {
                // Additional tilted diagonal crystal shockwave ring for grand AoE depth.
                Vec3 tiltX = new Vec3(Math.cos(phase * .2), .32, Math.sin(phase * .2)).normalize();
                Vec3 tiltY = side(tiltX);
                fx.orbit(at.add(0, .42 + b.progress * .35, 0), tiltX, tiltY, phase * .4,
                        reach * (.42 + .58 * b.progress), HANZE_ANIM_AURORA, .68 * (1.0 - b.progress * .5), 5);
            }
        } else {
            // Crisp localized hit / dissipation burst.
            double burstR = p.angle() == 1 ? Math.max(.35, r * 1.15) : Math.max(.55, reach * 1.15);
            fx.impact(at.add(0, .24, 0), forward, burstR, b.progress, .95);
        }
    }
}
