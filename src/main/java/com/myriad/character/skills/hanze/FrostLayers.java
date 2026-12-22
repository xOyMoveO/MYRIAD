package com.myriad.character.skills.hanze;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import net.minecraft.world.phys.Vec3;
import java.util.List;

import static com.myriad.character.ability.AbilityMeshBuilder.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Multi-plane 3D-layered HD animated 2D frost sprites with smooth inter-frame blending. */
final class FrostLayers {
    private final List<Quad> out;
    private final float fade;
    private final boolean low;
    private final long started;
    private final float age;
    private final int maxAdded;
    private final int totalLimit;
    private int count;

    FrostLayers(List<Quad> out, float fade, boolean low, long started, float age, int maxAdded, int totalLimit) {
        this.out = out;
        this.fade = fade;
        this.low = low;
        this.started = started;
        this.age = age;
        this.maxAdded = maxAdded;
        this.totalLimit = totalLimit;
    }

    FrostLayers(List<Quad> out, float fade, boolean low, long started, float age, int totalLimit) {
        this(out, fade, low, started, age, low ? 48 : 220, totalLimit);
    }

    void plane(Vec3 at, Vec3 right, Vec3 up, double width, double height, int material, double alpha) {
        plane(at, right, up, width, height, material, 0xFFFFFF, alpha, FrostFlipbook.sample(material, started, age, 0));
    }

    void plane(Vec3 at, Vec3 right, Vec3 up, double width, double height, int material, double alpha, int offset) {
        plane(at, right, up, width, height, material, 0xFFFFFF, alpha, FrostFlipbook.sample(material, started, age, offset));
    }

    void plane(Vec3 at, Vec3 right, Vec3 up, double width, double height, int material, int tint,
               double alpha, FrostFlipbook.Blend frames) {
        if (width <= 1e-6 || height <= 1e-6 || alpha * fade <= 0.002) return;
        double mix = low ? 0.0 : frames.mix();
        int cost = mix > 0.001 ? 4 : 2;
        if (count + cost > maxAdded || out.size() + cost > totalLimit) return;
        if (right.lengthSqr() < 1e-8 || up.lengthSqr() < 1e-8) return;
        Vec3 r = right.normalize().scale(width), u = up.normalize().scale(height);
        Vec3 a = at.subtract(r).subtract(u), b = at.add(r).subtract(u),
                c = at.add(r).add(u), d = at.subtract(r).add(u);
        double opacity = Math.clamp(alpha * fade, 0.0, 1.0);
        faces(a, b, c, d, material, tint, (float) (opacity * (1.0 - mix)), frames.current());
        if (mix > 0.001) {
            faces(a, b, c, d, material, tint, (float) (opacity * mix), frames.next());
        }
        count += cost;
    }

    private void faces(Vec3 a, Vec3 b, Vec3 c, Vec3 d, int material, int tint, float opacity, FrostFlipbook.Cell cell) {
        if (opacity <= 0.002f) return;
        out.add(new Quad(a, b, c, d, tint, opacity, material, false, cell.u0(), cell.u1(), cell.v0(), cell.v1()));
        out.add(new Quad(d, c, b, a, tint, opacity, material, true, cell.u0(), cell.u1(), cell.v0(), cell.v1()));
    }

    /** Rotated circular sprite in any 3D plane (ground XZ, flight cross-section, or tilted diagonal). */
    void orbit(Vec3 at, Vec3 s, Vec3 u, double angle, double radius, int material, double alpha, int offset) {
        orbit(at, s, u, angle, radius, material, 0xFFFFFF, alpha, FrostFlipbook.sample(material, started, age, offset));
    }

    void orbit(Vec3 at, Vec3 s, Vec3 u, double angle, double radius, int material, int tint,
               double alpha, FrostFlipbook.Blend frames) {
        Vec3 sn = s.lengthSqr() < 1e-8 ? X : s.normalize();
        Vec3 un = u.lengthSqr() < 1e-8 ? Z : u.normalize();
        Vec3 x = sn.scale(Math.cos(angle)).add(un.scale(Math.sin(angle)));
        Vec3 y = un.scale(Math.cos(angle)).subtract(sn.scale(Math.sin(angle)));
        plane(at, x, y, radius, radius, material, tint, alpha, frames);
    }

    /** Directional frost stream aligned so the spearhead (+U) leads from `from` toward `to`. */
    void stream(Vec3 from, Vec3 to, Vec3 across, double width, double alpha, int offset) {
        Vec3 delta = to.subtract(from);
        double len = delta.length();
        if (len < 1e-5) return;
        Vec3 axis = delta.scale(1.0 / len);
        Vec3 span = across.subtract(axis.scale(axis.dot(across)));
        if (span.lengthSqr() < 1e-8) span = side(axis);
        plane(from.lerp(to, .5), axis, span, len * .54, width, HANZE_ANIM_STREAM, 0xFFFFFF, alpha,
                FrostFlipbook.sample(HANZE_ANIM_STREAM, started, age, offset));
    }

    /** Multi-plane crossed glacial comet wake with staggered roll angles and independent phases. */
    void wake(Vec3 from, Vec3 to, double width, double phase, double alpha) {
        if (from.distanceToSqr(to) < 1e-8) return;
        Vec3 f = direction(from, to), s = side(f), u = s.cross(f).normalize();
        Vec3 center = from.lerp(to, .5);
        double half = from.distanceTo(to) * .58;
        int planes = low ? 1 : 2;
        for (int i = 0; i < planes; i++) {
            double a = phase * .22 + i * Math.PI * .42;
            Vec3 up = s.scale(Math.cos(a)).add(u.scale(Math.sin(a)));
            Vec3 pos = i == 0 ? center : center.add(up.scale(width * .14));
            plane(pos, f, up, half, width * (i == 0 ? 1.85 : 1.38), HANZE_ANIM_STREAM, 0xFFFFFF,
                    alpha * (i == 0 ? 1.0 : .62), FrostFlipbook.sample(HANZE_ANIM_STREAM, started, age, i * 3));
        }
    }

    /** Luminous additive frost-aurora halo perpendicular to `forward` (depth-tested via CenduGlowLayer). */
    void halo(Vec3 at, Vec3 forward, double radius, double phase, double alpha, int offset) {
        Vec3 f = forward.lengthSqr() < 1e-8 ? Z : forward.normalize();
        Vec3 s = side(f), u = s.cross(f).normalize();
        orbit(at, s, u, phase, radius, HANZE_ANIM_AURORA, alpha, offset);
    }

    /** Ground-hugging or planar crystal rune ring with optional raised additive aurora counter-layer. */
    void frostSeal(Vec3 at, double radius, double phase, double alpha) {
        orbit(at, X, Z, phase * .16, radius, HANZE_ANIM_RING, alpha, 0);
        if (!low) {
            orbit(at.add(0, .035, 0), X, Z, -phase * .28, radius * .94, HANZE_ANIM_AURORA, alpha * .64, 3);
        }
    }

    /** Radial crystalline ground fracture web (staged one-shot when progress >= 0, looping when < 0). */
    void fissure(Vec3 at, double radius, double phase, double alpha, double oneShotProgress) {
        FrostFlipbook.Blend blend = oneShotProgress >= 0
                ? FrostFlipbook.staged(oneShotProgress)
                : FrostFlipbook.sample(HANZE_ANIM_FISSURE, started, age, 0);
        orbit(at, X, Z, phase, radius, HANZE_ANIM_FISSURE, 0xFFFFFF, alpha, blend);
    }

    /** Translucent sculpted crystalline frost curtain / shield panel. */
    void veil(Vec3 at, Vec3 right, Vec3 up, double width, double height, double alpha, int offset) {
        plane(at, right, up, width, height, HANZE_ANIM_VEIL, 0xFFFFFF, alpha,
                FrostFlipbook.sample(HANZE_ANIM_VEIL, started, age, offset));
    }

    /** Crossed 3D twinkling snow-diamond & crystal motes constellation (additive glow). */
    void motes(Vec3 at, double radius, double height, double phase, double alpha, int offset) {
        Vec3 r1 = new Vec3(Math.cos(phase * .25), 0, Math.sin(phase * .25));
        plane(at, r1, UP, radius, height, HANZE_ANIM_MOTES, 0xFFFFFF, alpha,
                FrostFlipbook.sample(HANZE_ANIM_MOTES, started, age, offset));
        if (!low) {
            Vec3 r2 = new Vec3(-r1.z, 0, r1.x);
            plane(at.add(0, height * .12, 0), r2, UP, radius * .86, height * .86, HANZE_ANIM_MOTES, 0xFFFFFF,
                    alpha * .72, FrostFlipbook.sample(HANZE_ANIM_MOTES, started, age, offset + 4));
        }
    }

    /** Multi-plane 3D one-shot crystal shatter starburst: ignition -> bloom -> flying shards -> fade. */
    void impact(Vec3 at, Vec3 forward, double radius, double progress, double alpha) {
        Vec3 f = forward.lengthSqr() < 1e-8 ? Z : forward.normalize();
        Vec3 s = side(f), u = s.cross(f).normalize();
        double t = Math.clamp(progress, 0.0, 1.0);
        double bloom = 1.0 - Math.pow(1.0 - t, 3);
        double size = radius * (.46 + .74 * bloom);
        FrostFlipbook.Blend burst = FrostFlipbook.impact(t);
        plane(at, s, u, size, size, HANZE_ANIM_IMPACT, 0xFFFFFF, alpha, burst);
        if (!low) {
            // Orthogonal crossed plane gives full 3D volume from side & oblique cameras.
            plane(at.add(f.scale(.04)), f, u, size * .88, size * .88, HANZE_ANIM_IMPACT, 0xE6F9FF, alpha * .74, burst);
            // Expanding additive glacial aurora shockwave ring in horizontal plane.
            orbit(at, X, Z, t * .9, radius * (.24 + .96 * bloom), HANZE_ANIM_AURORA, alpha * .68 * (1.0 - t * .75), 2);
            // Rising additive snow-diamond scatter sparks.
            motes(at.add(0, radius * (.12 + .32 * bloom), 0), radius * (.35 + .55 * bloom),
                    radius * (.32 + .40 * bloom), t * 2.0, alpha * .72 * (1.0 - t * .6), 1);
        }
    }
}
