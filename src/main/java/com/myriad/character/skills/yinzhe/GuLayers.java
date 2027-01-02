package com.myriad.character.skills.yinzhe;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

/**
 * Multi-layer double-sided 3D spatial VFX for hero Yinzhe (殷蛰, theme 18).
 * Uses 5 dedicated HD 2D VFX textures (YINZHE_SLASH/THREAD/SIGIL/BURST/SWARM) with
 * Nanjiang emerald-venom, royal-violet, burnished-gold, and magenta-devour hierarchy.
 */
public final class GuLayers {
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private final List<Quad> out = new ArrayList<>(64);
    private final boolean reduced;
    private final double u;
    private final float fade;
    private final Vec3 origin, forward, side;

    private GuLayers(AbilityVfxPayload p, float age, boolean reduced) {
        this.reduced = reduced;
        this.u = Math.clamp(age / Math.max(1f, p.life()), 0.0, 1.0);
        this.fade = (float) Math.min(1.0, (1.0 - u) * 3.0);
        this.origin = p.from();
        Vec3 flat = p.to().subtract(origin).multiply(1, 0, 1);
        this.forward = flat.lengthSqr() < 1e-4 ? new Vec3(0, 0, 1) : flat.normalize();
        Vec3 s = forward.cross(UP);
        this.side = s.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : s.normalize();
    }

    public static List<Quad> build(AbilityVfxPayload p, float age, boolean reduced) {
        var g = new GuLayers(p, age, reduced);
        g.compose(p);
        return g.out;
    }

    private static double smooth(double v) {
        v = Math.clamp(v, 0, 1);
        return v * v * (3 - 2 * v);
    }

    private static double snapOut(double v) {
        v = Math.clamp(v, 0, 1);
        double inv = 1 - v;
        return 1 - inv * inv * inv;
    }

    private void plane(Vec3 center, Vec3 halfU, Vec3 halfV, int color, float alpha, int material) {
        if (out.size() + 2 > 190 || alpha <= 0.01f || fade <= 0.01f) return;
        float op = Math.clamp(alpha * fade, 0f, 1f);
        Vec3 a = center.subtract(halfU).add(halfV);
        Vec3 b = center.add(halfU).add(halfV);
        Vec3 c = center.add(halfU).subtract(halfV);
        Vec3 d = center.subtract(halfU).subtract(halfV);
        out.add(new Quad(a, b, c, d, color, op, material));
        out.add(new Quad(d, c, b, a, color, op, material, true));
    }

    private void groundDisc(Vec3 center, double radius, double spin, int color, float alpha, int material) {
        Vec3 ax = side.scale(Math.cos(spin)).add(forward.scale(Math.sin(spin)));
        Vec3 az = ax.cross(UP).normalize();
        plane(center, ax.scale(radius), az.scale(radius), color, alpha, material);
    }

    private void ribbon(Vec3 start, Vec3 end, double halfWidth, int color, float alpha, int material) {
        Vec3 diff = end.subtract(start);
        double len = diff.length();
        if (len < 0.05) return;
        Vec3 dir = diff.scale(1.0 / len);
        Vec3 p1 = dir.cross(UP);
        p1 = p1.lengthSqr() < 1e-4 ? side : p1.normalize();
        Vec3 p2 = dir.cross(p1).normalize();
        Vec3 mid = start.lerp(end, 0.5);
        plane(mid, dir.scale(len * 0.5), p1.scale(halfWidth), color, alpha, material);
        if (!reduced) {
            plane(mid, dir.scale(len * 0.5), p2.scale(halfWidth * 0.85), color, alpha * 0.82f, material);
        }
    }

    private void stroke(Vec3 a, Vec3 b, double thickness, int color, float alpha) {
        Vec3 span = b.subtract(a);
        if (span.lengthSqr() < 1e-5) return;
        Vec3 perp = span.cross(UP);
        perp = perp.lengthSqr() < 1e-5 ? side : perp.normalize();
        plane(a.lerp(b, 0.5), span.scale(0.5), perp.scale(thickness), color, alpha, 0);
    }

    private void outerSweetSpotArc(Vec3 center, double r, double deg) {
        int segs = reduced ? 10 : 18;
        Vec3 prevOuter = null, prevInner = null;
        for (int i = 0; i <= segs; i++) {
            double ang = Math.toRadians(deg * (i / (double) segs - 0.5));
            Vec3 radial = forward.scale(Math.cos(ang)).add(side.scale(Math.sin(ang)));
            Vec3 po = center.add(radial.scale(r)).add(0, 0.06, 0);
            Vec3 pi = center.add(radial.scale(Math.max(0.5, r - 1.0))).add(0, 0.05, 0);
            if (prevOuter != null) {
                stroke(prevOuter, po, 0.045, 0x4BFFB5, 0.86f);
                if (!reduced) stroke(prevInner, pi, 0.024, 0xF9DA82, 0.56f);
            }
            prevOuter = po;
            prevInner = pi;
        }
    }

    private void compose(AbilityVfxPayload p) {
        double r = Math.max(0.35, p.radius());
        switch (p.kind()) {
            case ARC -> buildArc(p, r);
            case TRAIL -> buildTrail(p);
            case FLIGHT -> buildFlight(p);
            case SHIELD -> buildShield(r);
            case SEAL -> buildSeal(p, r);
            case BURST -> buildBurst(p, r);
            case RETICLE -> groundDisc(origin.add(0, 0.06, 0), r, 0, 0x4BFFB5, 0.78f, YINZHE_SIGIL);
            case CHARGE -> {
                if (p.variant() == 1 && p.angle() == GuVisuals.ORBIT) {
                    var back = origin.add(0, 1.26, 0).subtract(forward.scale(.48));
                    for (int i = 0; i < 3; i++) {
                        double phase = (i + (reduced ? 0 : u)) * Math.PI * 2 / 3;
                        var at = back.add(side.scale(.55 * Math.cos(phase))).add(0, .36 * Math.sin(phase), 0);
                        plane(at, side.scale(.16), UP.scale(.14), 0xFFD561, .98f, YINZHE_SWARM);
                        if (!reduced) plane(at, forward.scale(.13), UP.scale(.12), 0xFFF2A0, .8f, YINZHE_SWARM);
                    }
                } else if (!reduced) {
                    groundDisc(origin.add(0, 0.06, 0), r * 0.9, u * 1.4, 0xA84EF5, 0.55f, YINZHE_SIGIL);
                }
            }
            default -> {}
        }
    }

    private void buildArc(AbilityVfxPayload p, double r) {
        double expand = 0.80 + 0.20 * snapOut(Math.min(1.0, u * 3.2));
        if (p.angle() <= 52.0) {
            // Piercing chitin fang thrust (3rd basic hit / Q2 注蛊)
            Vec3 start = origin.add(0, 0.25, 0).add(forward.scale(.28));
            Vec3 tip = start.add(forward.scale(Math.max(0, r * expand - .28)));
            ribbon(start, tip, 0.28, 0x260842, 0.84f, YINZHE_THREAD);
            ribbon(start, tip, 0.16, 0x4DFFBC, 0.98f, YINZHE_THREAD);
            // Twin flaring serrated fang crests along thrust axis
            Vec3 mid = start.lerp(tip, 0.68);
            plane(mid, side.scale(0.62 * expand), forward.scale(-r * 0.31), 0x4BFFB5, 0.92f, YINZHE_SLASH);
            if (!reduced) {
                plane(mid.add(0, 0.10, 0), UP.scale(0.55 * expand), forward.scale(-r * 0.27), 0xBD56F8, 0.82f, YINZHE_SLASH);
                plane(tip, side.scale(0.34), UP.scale(0.34), 0xF9DA82, 0.88f, YINZHE_BURST);
            }
            return;
        }
        // Wide sweeping serrated chitin crescent (Basic 1/2/4 & Q1 裂骨)
        if (r >= 3.8 && p.angle() >= 100.0) {
            outerSweetSpotArc(origin.add(0, -.65, 0), r, p.angle());
        }
        // ARC already starts .65 above the floor. Keep the swipe below the reticle,
        // and map one continuous U range to each ribbon instead of projecting across the eye.
        double half = Math.toRadians(Math.min(165.0, p.angle()) * .5);
        double head = reduced ? 1 : snapOut(Math.min(1, u*2.2));
        double tail = reduced ? 0 : .85*smooth((u-.45)/.55);
        double reach = r*expand;
        crescent(half, tail, head, reach, .32, .19, 0x4EFFB8, .93f);
        if (!reduced) {
            crescent(half, tail, Math.max(tail,head-.08), reach*.93, .13, -.17, 0xBD56F8, .77f);
            crescent(half, tail, head, reach*.99, .09, .29, 0xFFD478, .75f);
            for (int i=0; i<3; i++) {
                double a = (Math.max(0,head-i*.045)*2-1)*half;
                Vec3 dir = forward.scale(Math.cos(a)).add(side.scale(Math.sin(a)));
                Vec3 pt = origin.add(dir.scale(reach*(.87+i*.042))).add(0,.29+.14*i,0);
                plane(pt,dir.cross(UP).scale(.09),UP.scale(.09),i==0 ? 0x62FFD0 : 0xF9DA82,.84f,YINZHE_SWARM);
            }
        }
    }

    private void crescent(double half, double tail, double head, double radius, double width,
                          double tilt, int color, float alpha) {
        int n = reduced ? 8 : 15;
        for (int i=0; i<n && out.size()+2<=190; i++) {
            double a = Math.max(tail,i/(double)n), b = Math.min(head,(i+1.0)/n);
            if (b<=a) continue;
            Vec3 ia = edge(half,a,radius,width,tilt);
            Vec3 ib = edge(half,b,radius,width,tilt);
            Vec3 oa = edge(half,a,radius,0,tilt);
            Vec3 ob = edge(half,b,radius,0,tilt);
            out.add(new Quad(ia,ib,ob,oa,color,alpha*fade,YINZHE_SLASH,false,(float)a,(float)b));
            out.add(new Quad(oa,ob,ib,ia,color,alpha*fade,YINZHE_SLASH,true,(float)a,(float)b));
        }
    }

    private Vec3 edge(double half, double fraction, double radius, double width, double tilt) {
        double x = fraction*2-1;
        Vec3 dir = forward.scale(Math.cos(x*half)).add(side.scale(Math.sin(x*half)));
        return origin.add(dir.scale(radius*(1-width))).add(0,.31+tilt*x-width*.62,0);
    }

    private void buildTrail(AbilityVfxPayload p) {
        Vec3 from = p.from(), to = p.to();
        boolean devour = p.variant() == 6;
        boolean siphon = p.variant() == 3;
        int outerCol = devour ? 0xE64BFF : siphon ? 0xC63890 : 0xA84CF5;
        int coreCol = devour ? 0xFFD978 : siphon ? 0xFF7CA8 : 0x62FFD0;
        int signal = p.variant() == 1 ? (int) p.angle() : 0;
        if (signal == 1 || signal == GuVisuals.RECOVERY) {
            outerCol = 0x14BE81;
            coreCol = 0x8BFFD6;
        } else if (signal == 3 || signal == GuVisuals.ECHO) {
            outerCol = signal == 3 ? 0x41DE89 : 0xA43AFF;
            coreCol = 0xFFE378;
        }
        if (signal == GuVisuals.RECOVERY) {
            if (reduced) stroke(from, to, .025, coreCol, .7f);
            else for (int i = 0; i < 5; i++) {
                var at = from.lerp(to, Math.clamp(1.4 * u - .1 * i, 0, 1))
                        .add(side.scale(.11 * Math.sin(i + 8 * u))).add(0, .12 * Math.cos(i + 8 * u), 0);
                plane(at, side.scale(.075), UP.scale(.075), coreCol, .94f, YINZHE_SWARM);
            }
            return;
        }
        ribbon(from, to, devour ? 0.28 : 0.22, outerCol, 0.92f, YINZHE_THREAD);
        ribbon(from, to, devour ? 0.13 : 0.10, coreCol, 0.98f, YINZHE_THREAD);
        if (!reduced) {
            int bugs = devour || signal == 3 ? 4 : signal == 1 ? 1 : 2;
            Vec3 diff = to.subtract(from);
            Vec3 perp = diff.cross(UP);
            perp = perp.lengthSqr() < 1e-4 ? side : perp.normalize();
            for (int i = 0; i < bugs; i++) {
                double prog = Math.clamp(u * 1.15 - i * 0.22, 0.05, 0.95);
                double wob = Math.sin(u * 12.0 + i * 2.1) * 0.14;
                Vec3 at = from.lerp(to, prog).add(perp.scale(wob)).add(0, Math.cos(u * 10.0 + i) * 0.08, 0);
                plane(at, perp.scale(0.10), UP.scale(0.10), i % 2 == 0 ? coreCol : 0xF9DA82, 0.88f, YINZHE_SWARM);
            }
        }
    }

    private void buildFlight(AbilityVfxPayload p) {
        // W long-press chitin hook projectile: 3D faceted fang-dart head + taut purple-gold silk cord!
        Vec3 from = p.from(), to = p.to();
        Vec3 diff = to.subtract(from);
        double len = diff.length();
        Vec3 dir = len < 1e-4 ? forward : diff.scale(1.0 / len);
        Vec3 right = dir.cross(UP);
        right = right.lengthSqr() < 1e-4 ? side : right.normalize();
        Vec3 up3 = right.cross(dir).normalize();

        // Trailing braided gu silk cord
        ribbon(from, to, 0.15, 0xB84EF5, 0.90f, YINZHE_THREAD);
        ribbon(from, to, 0.07, 0xFCE08A, 0.98f, YINZHE_THREAD);

        // 3D faceted chitin hook-dart body (4 crossed volumetric fins + glowing emerald fang core)
        Vec3 head = to;
        Vec3 finLen = dir.scale(0.42);
        plane(head.subtract(dir.scale(0.18)), right.scale(0.24), finLen, 0x260842, 0.96f, YINZHE_SLASH);
        plane(head.subtract(dir.scale(0.18)), up3.scale(0.24), finLen, 0x260842, 0.96f, YINZHE_SLASH);
        plane(head.subtract(dir.scale(0.12)), right.scale(0.20), dir.scale(0.36), 0x4BFFB5, 0.98f, YINZHE_SLASH);
        plane(head.subtract(dir.scale(0.12)), up3.scale(0.20), dir.scale(0.36), 0xF9DA82, 0.94f, YINZHE_SLASH);
        if (!reduced) {
            plane(head, right.scale(0.28), up3.scale(0.28), 0x8AFFD4, 0.88f, YINZHE_BURST);
        }
    }

    private void buildShield(double r) {
        // E-II 蜕壳: Low-slung translucent curved chitin carapace petals & gilded silk ribs (clear of 1P eye height!).
        double spin = reduced ? 0.0 : u * Math.PI * 1.8;
        groundDisc(origin.add(0, 0.05, 0), r, spin * 0.6, 0xD69B46, 0.72f, YINZHE_SIGIL);
        int plates = reduced ? 4 : 6;
        double orbitR = r * 0.92;
        for (int i = 0; i < plates; i++) {
            double ang = spin + i * (Math.PI * 2.0 / plates);
            Vec3 radial = new Vec3(Math.cos(ang), 0, Math.sin(ang));
            Vec3 tangent = radial.cross(UP).normalize();
            double h = 0.68 + (reduced ? 0.0 : Math.sin(u * 8.0 + i * 1.3) * 0.09);
            Vec3 at = origin.add(radial.scale(orbitR)).add(0, h, 0);
            // Curved translucent amethyst-chitin carapace arc tilted gently outward
            plane(at, tangent.scale(0.42), UP.scale(0.32).add(radial.scale(0.16)), 0x4A1B82, 0.76f, YINZHE_SLASH);
            // Burnished gold upper chitin spine
            plane(at.add(radial.scale(0.05)).add(0, 0.08, 0), tangent.scale(0.38), UP.scale(0.24).add(radial.scale(0.12)),
                    i % 2 == 0 ? 0xF6D372 : 0x52FFB8, 0.82f, YINZHE_SLASH);
            if (!reduced) {
                double nextAng = spin + (i + 1) * (Math.PI * 2.0 / plates);
                Vec3 nextAt = origin.add(new Vec3(Math.cos(nextAng), 0, Math.sin(nextAng)).scale(orbitR)).add(0, h, 0);
                ribbon(at, nextAt, 0.06, 0xCA5CFF, 0.68f, YINZHE_THREAD);
            }
        }
    }

    private void buildSeal(AbilityVfxPayload p, double r) {
        // Case 1: R-I 万蛊噬心 0.45s lock telegraph (contracting crimson-magenta & gold witchcraft hex!).
        if (p.variant() == 6) {
            double charge = smooth(u);
            double shrink = r * (1.35 - 0.72 * charge);
            groundDisc(origin.add(0, 0.06, 0), r * 1.05, reduced ? 0 : u * 1.8, 0xC842F5, 0.80f, YINZHE_SIGIL);
            groundDisc(origin.add(0, 0.09, 0), shrink, reduced ? 0 : -u * 4.2, 0xFF6AE8, 0.94f, YINZHE_SIGIL);
            if (!reduced) {
                for (int i = 0; i < 4; i++) {
                    double a = i * (Math.PI * 0.5) + u * 2.6;
                    Vec3 dir = new Vec3(Math.cos(a), 0, Math.sin(a));
                    Vec3 bottom = origin.add(dir.scale(shrink)).add(0, 0.10, 0);
                    Vec3 top = origin.add(dir.scale(shrink * 0.45)).add(0, 1.95, 0);
                    ribbon(bottom, top, 0.09, i % 2 == 0 ? 0xFF6AE8 : 0xFFD972, 0.86f, YINZHE_THREAD);
                }
            }
            return;
        }
        // Case 2: R-II 万蛊朝宗 Hive field (large radius >= 5): twin Nanjiang ground arrays + swirling 3D insect vortex!
        if (r >= 5.0) {
            double rot = reduced ? 0.0 : u * 1.1;
            groundDisc(origin.add(0, 0.05, 0), r, rot, 0xC456FA, 0.80f, YINZHE_SIGIL);
            groundDisc(origin.add(0, 0.08, 0), r * 0.78, -rot * 1.4, 0xF7D572, 0.72f, YINZHE_SIGIL);
            int swarmCount = reduced ? 4 : 12;
            for (int i = 0; i < swarmCount; i++) {
                double a = (Math.PI * 2.0 * i / swarmCount) + u * 2.8;
                // Keep swirling insects along the outer perimeter (0.76..0.96*r) so none jump close to 1P eyes.
                double rad = r * (0.76 + 0.20 * Math.sin(i * 1.7 + u * 4.0));
                double h = 0.45 + ((i % 4) * 0.38) + Math.sin(u * 6.0 + i) * 0.18;
                Vec3 dir = new Vec3(Math.cos(a), 0, Math.sin(a));
                Vec3 pt = origin.add(dir.scale(rad)).add(0, h, 0);
                Vec3 tan = dir.cross(UP).normalize();
                int col = i % 3 == 0 ? 0x4EFFB8 : i % 3 == 1 ? 0xD26AFF : 0xFFE088;
                plane(pt, tan.scale(0.13), UP.scale(0.12), col, 0.86f, YINZHE_SWARM);
            }
            return;
        }
        // Case 3: E-I transformed venom cloud or transformation ring (r < 5)
        double spin = reduced ? 0.0 : u * 1.6;
        groundDisc(origin.add(0, 0.06, 0), r, spin, 0x3EF0A6, 0.82f, YINZHE_SIGIL);
        groundDisc(origin.add(0, 0.08, 0), r * 0.68, -spin * 1.5, 0xB84EF5, 0.68f, YINZHE_SIGIL);
        if (!reduced) {
            for (int i = 0; i < 6; i++) {
                double a = i * (Math.PI / 3.0) + u * 2.2;
                double rad = r * (0.35 + 0.55 * ((u + i * 0.17) % 1.0));
                Vec3 pt = origin.add(Math.cos(a) * rad, 0.25 + 0.95 * ((u + i * 0.17) % 1.0), Math.sin(a) * rad);
                plane(pt, side.scale(0.10), UP.scale(0.11), i % 2 == 0 ? 0x58FFD0 : 0xCC62FF, 0.80f, YINZHE_SWARM);
            }
        }
    }

    private void buildBurst(AbilityVfxPayload p, double r) {
        boolean devour = p.variant() == 6;
        double expand = 0.45 + 0.72 * snapOut(Math.min(1.0, u * 2.4));
        int primary = devour ? 0xFF62EB : 0x4EFFB8;
        int accent = devour ? 0xFFD972 : 0xC054FA;

        // Ground expanding witchcraft impact seal
        groundDisc(origin.add(0, 0.06, 0), r * expand, reduced ? 0 : u * 1.4, accent, 0.84f, YINZHE_SIGIL);
        // Crossed 3D radial chitin-shard starburst planes (reads clearly from every horizontal & aerial angle)
        double burstR = Math.min(2.4, r * 0.82) * expand;
        Vec3 mid = origin.add(0, Math.min(1.1, r * 0.42), 0);
        plane(mid, side.scale(burstR), UP.scale(burstR * 0.92), primary, 0.95f, YINZHE_BURST);
        plane(mid, forward.scale(burstR), UP.scale(burstR * 0.92), accent, 0.88f, YINZHE_BURST);
        if (!reduced) {
            if (devour) {
                // Dark-gold cocoon rupture contrast layer
                plane(mid, side.scale(burstR * 0.65), UP.scale(burstR * 0.65), 0x240638, 0.85f, YINZHE_BURST);
                plane(mid.add(0, 0.12, 0), side.scale(burstR * 0.95), forward.scale(burstR * 0.95), 0xFFE38A, 0.82f, YINZHE_BURST);
            }
            // Outward scattering fluttering gu-insects & gilded sparks
            int count = devour ? 10 : 6;
            for (int i = 0; i < count; i++) {
                double a = (Math.PI * 2.0 * i / count) + u * 0.9;
                Vec3 rad = new Vec3(Math.cos(a), 0, Math.sin(a));
                double dist = r * (0.42 + 0.68 * snapOut(u));
                double h = 0.32 + Math.sin(Math.PI * u) * (0.55 + (i % 3) * 0.25);
                Vec3 pt = origin.add(rad.scale(dist)).add(0, h, 0);
                plane(pt, rad.cross(UP).scale(0.11), UP.scale(0.12),
                        i % 2 == 0 ? primary : 0xFFE088, 0.86f, YINZHE_SWARM);
            }
        }
    }
}
