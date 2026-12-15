package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityMeshBuilder;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.network.payload.AbilityVfxPayload;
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
                && (p.kind() == SEAL && p.angle()==CenduVfx.FRACTURE || p.kind() == SHIELD || p.kind() == BEAM && (p.variant() == 4 || p.angle() == CenduVfx.LOCKED)
                    || p.kind() == ARC && p.life() == 3);
    }

    public static boolean replaces(AbilityVfxPayload next, AbilityVfxPayload old) {
        return refreshes(next) && refreshes(old) && next.owner() == old.owner() && next.variant() == old.variant()
                && next.kind() == old.kind() && (next.kind()!=SEAL || next.angle()==old.angle()) && next.anchor() == old.anchor()
                && (next.kind() == SHIELD || Math.abs(next.radius() - old.radius()) < .02);
    }

    public static List<Quad> build(AbilityVfxPayload p, float age, boolean reduced) {
        return build(p,age,reduced,reduced ? 0 : 2);
    }

    public static List<Quad> build(AbilityVfxPayload p, float age, boolean reduced, int quality) {
        if (!p.valid() || age<0 || age>=p.life()) return List.of();
        int q = reduced ? 0 : Math.clamp(quality, 0, 3);
        var mesh = new AbilityMeshBuilder(p, age, q == 0, BUDGET);
        int frame = Math.min(3, (int) (mesh.progress * 4));
        Vec3 forward = direction(p.from(), p.to());
        switch (p.kind()) {
            case CHARGE -> charge(mesh, p, forward, frame, q);
            case BEAM -> {
                if (p.angle()==CenduVfx.PREVIEW) preview(mesh,p,forward);
                else if (p.variant() == 4) guard(mesh, p, forward, q);
                else if (p.angle() == CenduVfx.LOCKED) lineWarning(mesh, p, forward, q);
                else thrust(mesh, p, forward, frame, q);
            }
            case TRAIL -> wake(mesh, p, forward, frame, q);
            case ARC -> sweep(mesh, p, forward, frame, q);
            case BURST -> impact(mesh, p, forward, frame, q);
            case SHIELD -> shield(mesh, p, q);
            case SEAL -> refund(mesh, p, frame, q);
            default -> { }
        }
        return mesh.result();
    }

    private static double easeOutQuart(double t) {
        double inv = 1 - Math.clamp(t, 0, 1);
        return 1 - inv * inv * inv * inv;
    }

    private static double easeOutQuad(double t) {
        double inv = 1 - Math.clamp(t, 0, 1);
        return 1 - inv * inv;
    }

    private static double heroFlash(double t) {
        return Math.max(0, 1 - t / .30);
    }

    private static int cycleFrame(AbilityVfxPayload p, double age) {
        return Math.floorMod((int) Math.floor((p.started() + age) * .65), 4);
    }

    private static void charge(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int frame, int quality) {
        Vec3 right = side(f), localUp = right.cross(f).normalize();
        double pull = easeOutQuad(g.progress);
        double radius = p.radius() * (1.35 - .72 * pull);
        g.frame(p.from(), right, localUp, radius, radius, CENDU_RIM, frame, .88);
        g.frame(p.from(), right, localUp, radius * 1.08, radius * 1.08,
                CENDU_GLOW_BURST, frame, IVORY, .30 + .32 * g.progress);
        g.frame(p.from(), f, localUp, radius * 1.48, radius * .72, CENDU_EDGE, frame, .94);
        if (quality >= 1) {
            g.frame(p.from(), right, localUp, radius * 1.52, radius * 1.28, CENDU_FLAKES, frame, .82);
        }
        if (quality >= 3) {
            g.frame(p.from().add(f.scale(.08)), right, localUp, radius * 1.32, radius * 1.32,
                    CENDU_WAKE, (frame + 2) & 3, .62 * (1 - .3 * g.progress));
        }
    }

    private static void preview(AbilityMeshBuilder g,AbilityVfxPayload p,Vec3 f) {
        double length=p.from().distanceTo(p.to());
        Vec3 right=side(f),up=right.cross(f).normalize();
        Vec3 start=p.from().add(f.scale(Math.min(.35,length)));
        Vec3 split=p.from().add(f.scale(Math.min(length,MeasureTide.TIP_START)));
        if (length>.35) g.line(start,split,up,.018,IVORY,.8);
        if (length>MeasureTide.TIP_START) g.line(split,p.to(),up,.035,TEAL,.94);
        double perfectEnd = Math.max(MeasureTide.PERFECT_START, length - 1.0);
        for (double at:new double[]{MeasureTide.PERFECT_START,perfectEnd})
            if (length>=at) g.frame(p.from().add(f.scale(at)),right,up,.24,.24,CENDU_RIM,1,COPPER,.96);
    }

    private static void thrust(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int frame, int quality) {
        double length = p.from().distanceTo(p.to());
        if (length < .025) return;
        double ease = easeOutQuart(g.progress);
        Vec3 right = side(f), localUp = right.cross(f).normalize();
        Vec3 from = p.from().lerp(p.to(), Math.min(.28, .44 / length) + ease * .36);
        Vec3 to = p.to();
        double halfLength = from.distanceTo(to) / 2;
        double width = p.radius() * (1.05 + .58 * ease);
        boolean crestWave = p.angle() == CenduVfx.CREST_WAVE;
        if (crestWave || p.angle()==CenduVfx.SPIRAL) {
            width = p.variant()==7 ? .62 : width*1.45;
            for (int i=1;i<=3;i++) {
                var bead=from.lerp(to,i*.25);
                g.frame(bead,right,localUp,width*1.3,width*1.3,CENDU_RIM,frame,i==3?COPPER:TEAL,.88);
            }
            int helixSteps = switch (quality) { case 0 -> 8; case 1 -> 10; case 2 -> 12; default -> 16; };
            Vec3 last=from;
            for (int i=1;i<=helixSteps;i++) {
                double angle=i*Math.PI/3+g.age*.5;
                Vec3 next=from.lerp(to,(double)i/helixSteps).add(right.scale(width*.68*Math.sin(angle)))
                        .add(localUp.scale(width*.68*Math.cos(angle)));
                g.line(last,next,localUp,.045,TEAL,.75);
                last=next;
            }
            g.frame(to,right,localUp,width*1.75,width*.9,CENDU_WAKE,frame,IVORY,.92);
        }
        Vec3 mid = from.lerp(to, .5);
        double flash = heroFlash(g.progress);
        // Crossed 3D piercing lance planes so thrust reads clearly in 1st- and 3rd-person.
        g.frame(mid, f, localUp, halfLength, width * 1.18, CENDU_EDGE, frame, .98 * (1 - .20 * g.progress));
        g.frame(mid, f, right, halfLength, width * .76, CENDU_EDGE, frame, .84 * (1 - .28 * g.progress));
        g.line(from.lerp(to, .26), to, localUp, width * .32, crestWave ? TEAL : IVORY, .96 * (1 - .62 * g.progress));
        g.frame(mid, f, localUp, halfLength, width * 1.65, CENDU_GLOW_LINE, frame, crestWave ? TIDE_LIGHT : WARM_LIGHT, .34 * (1 - .55 * g.progress));
        g.frame(to, right, localUp, width * 1.35, width * 1.12, CENDU_GLOW_BURST, frame, IVORY, .44 * flash);
        if (quality >= 1) {
            // Coaxial tidal shock-ring positioned forward near the strike (strictly inside [from, to]).
            Vec3 ringAt = from.lerp(to, .76);
            double ringR = width * (.95 + .65 * ease);
            g.frame(ringAt, right, localUp, ringR, ringR, CENDU_RIM, frame, .84 * (1 - .42 * g.progress));
            Vec3 under = mid.subtract(localUp.scale(width * .24));
            g.frame(under, f, localUp, halfLength, width * 1.28, CENDU_WAKE, frame, .78 * (1 - .25 * g.progress));
            if (quality >= 2) {
                g.frame(under, f, right, halfLength, width * 1.48, CENDU_WAKE, frame, .70 * (1 - .30 * g.progress));
                g.frame(under, f, right, halfLength, width * 1.75, CENDU_GLOW_LINE, frame, TIDE_LIGHT, .30 * (1 - .55 * g.progress));
                if (g.progress > .12) g.frame(from.lerp(to, .74), f, right, halfLength * .42, width * 1.95,
                        CENDU_FLAKES, frame, .92 * (1 - .28 * g.progress));
            }
            if (quality >= 3 && g.progress > .08) {
                Vec3 spray = from.lerp(to, .86).subtract(UP.scale(.18 * g.progress * g.progress));
                g.frame(spray, f, localUp, halfLength * .32, width * 1.65,
                        CENDU_FLAKES, (frame + 1) & 3, IVORY, .82 * (1 - .40 * g.progress));
            }
        }
    }

    private static void wake(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int frame, int quality) {
        if (p.from().distanceToSqr(p.to()) < 1e-8) return;
        Vec3 groundFrom = p.from().add(0, -.31, 0);
        Vec3 groundTo = p.to().add(0, -.31, 0);
        Vec3 mid = groundFrom.lerp(groundTo, .5), right = side(f);
        Vec3 rise = right.cross(f).normalize();
        double halfLength = groundFrom.distanceTo(groundTo) * .5;
        boolean dash = p.variant() == 7 || p.variant() == 2, retreat = p.variant() == 3;
        double ease = easeOutQuad(g.progress);
        double fadeCurve = Math.pow(1 - g.progress, 1.4);
        double baseWidth = dash ? .56 : retreat ? .42 : .48;
        double width = baseWidth * (1 + .36 * ease);
        g.frame(mid, f, right, halfLength, width, CENDU_WAKE, frame, .90 * fadeCurve);
        if (dash) for (int sign : new int[]{-1,1}) {
            var wing = groundFrom.add(right.scale(sign*width)).add(0,.22*ease,0);
            g.line(groundTo,wing,UP,.056,TEAL,.84*fadeCurve);
            if (quality >= 1) g.frame(wing,f,UP,halfLength,.25,CENDU_FLAKES,frame,.82*fadeCurve);
        }
        // Faint grounded center spine keeps consecutive steps connected without rigid rail tracks.
        g.line(groundFrom, groundTo, UP, .018, retreat ? TEAL : COPPER, .16 * (1 - .72 * g.progress));
        g.frame(mid.add(0, .018, 0), f, right, halfLength, width * 1.18,
                CENDU_GLOW_LINE, frame, retreat ? TIDE_LIGHT : WARM_LIGHT, (dash ? .28 : .20) * fadeCurve);
        if (quality >= 1) {
            Vec3 lifted = mid.add(rise.scale(dash ? .36 : .18));
            if (dash) {
                // Single live 3D bow-wave prow surging ahead of the caster; age=2 keeps only a compact crest.
                if (g.age < .05) {
                    Vec3 prowCenter = groundTo.add(rise.scale(.56));
                    if (quality >= 2) {
                        double wingLen = .92;
                        for (int sign : new int[]{-1, 1}) {
                            Vec3 wingDir = f.scale(.76).subtract(right.scale(sign * .65)).normalize();
                            Vec3 wingUp = rise.scale(.45).add(right.scale(sign * .89)).normalize();
                            Vec3 wingPos = prowCenter.add(right.scale(sign * .62)).subtract(f.scale(.45));
                            g.frame(wingPos, wingDir, wingUp, wingLen, .34, CENDU_EDGE, frame, .96);
                            g.frame(wingPos.subtract(rise.scale(.10)), wingDir, wingUp, wingLen * .94, .40,
                                    CENDU_WAKE, frame, .86);
                        }
                    }
                    g.frame(prowCenter.add(f.scale(.35)), f, right, .78, .44, CENDU_EDGE, frame, .98);
                    g.frame(prowCenter.add(f.scale(.25)).subtract(rise.scale(.08)), f, right, .82, .58,
                            CENDU_WAKE, frame, .88);
                    g.frame(prowCenter.add(f.scale(.28)), f, right, .72, width * 1.10,
                            CENDU_GLOW_LINE, frame, IVORY, .34);
                } else if (g.progress >= .20 && g.progress < .32) {
                    double crestAlpha = 1 - (g.progress - .20) / .12;
                    g.frame(groundTo.add(rise.scale(.22)).add(f.scale(.25)), f, right, .40, .20,
                            CENDU_EDGE, frame, .65 * crestAlpha);
                }
            } else {
                Vec3 offset = right.scale(baseWidth * .38);
                g.frame(lifted, f, rise, halfLength, width * .86, CENDU_WAKE, frame, .82 * fadeCurve);
                if (quality >= 2) {
                    g.frame(lifted.subtract(offset.scale(.45)), f, rise, halfLength, width * 1.02,
                            CENDU_GLOW_LINE, frame, TIDE_LIGHT, .24 * fadeCurve);
                }
            }
            if (quality >= 2 && g.progress > .15) {
                double alternation = (p.started() & 1) == 0 ? 1 : -1;
                double arcY = .14 + .32 * g.progress - .22 * g.progress * g.progress;
                var spray = mid.add(rise.scale(arcY)).add(right.scale(alternation * baseWidth * .44));
                g.frame(spray, f, right, halfLength * (1 - .36 * g.progress), width * .95,
                        CENDU_FLAKES, frame, .92 * (1 - .42 * g.progress));
                if (quality >= 3) {
                    var mirror = mid.add(rise.scale(arcY * .85)).add(right.scale(-alternation * baseWidth * .52));
                    g.frame(mirror, f, right, halfLength * (1 - .42 * g.progress), width * .76,
                            CENDU_FLAKES, (frame + 2) & 3, IVORY, .76 * (1 - .48 * g.progress));
                }
            }
        }
    }

    private static void guard(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int quality) {
        if (p.from().distanceToSqr(p.to()) < 1e-8) return;
        int frame = cycleFrame(p, g.age);
        Vec3 right = side(f), bound = right.scale(p.radius());
        Vec3 a = p.from().add(bound), b = p.to().add(bound);
        Vec3 c = p.to().subtract(bound), d = p.from().subtract(bound);
        boolean active = p.angle() == CenduVfx.BRACED;
        g.quad(a, b, c, d, SHADE, active ? .26 : .13, 0);
        g.line(p.from(), p.to(), UP, .025, active ? IVORY : COPPER, .84);
        g.line(a, b, UP, .052, active ? IVORY : COPPER, .92);
        g.line(d, c, UP, .052, active ? IVORY : COPPER, .92);
        g.line(a, d, UP, .052, COPPER, .90);
        g.line(b, c, UP, .052, COPPER, .90);
        if (quality >= 1) {
            Vec3 mid = p.from().lerp(p.to(), .5).add(0, .014, 0);
            g.frame(mid, f, right, p.from().distanceTo(p.to()) * .5, p.radius() * .94,
                    CENDU_WAKE, frame, active ? .62 : .34);
            if (quality >= 2) {
                Vec3 rail = p.to().add(0, .025, 0);
                g.frame(rail, right, UP, p.radius() * .84, .14,
                        CENDU_EDGE, frame, active ? .82 : .44);
                if (active) {
                    g.frame(rail, right, UP, p.radius(), .20, CENDU_GLOW_LINE, frame, WARM_LIGHT, .36);
                    g.frame(mid, f, right, p.from().distanceTo(p.to()) * .5, p.radius() * .85,
                            CENDU_GLOW_LINE, frame, TIDE_LIGHT, .20);
                }
            }
            if (quality >= 3 && active) {
                g.frame(a.lerp(b, .5).add(0, .028, 0), f, UP, p.from().distanceTo(p.to()) * .5, .10,
                        CENDU_GLOW_LINE, frame, TIDE_LIGHT, .24);
                g.frame(d.lerp(c, .5).add(0, .028, 0), f, UP, p.from().distanceTo(p.to()) * .5, .10,
                        CENDU_GLOW_LINE, frame, TIDE_LIGHT, .24);
            }
        }
    }

    private static void lineWarning(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int quality) {
        Vec3 from = p.from(), to = p.to(), right = side(f);
        double length = from.distanceTo(to);
        if (length < .025) return;
        int frame = cycleFrame(p, g.age);
        boolean full = p.radius() > .25;
        Vec3 lane = right.scale(full ? .85 : .4);
        g.line(from,to.add(lane),UP,.04,TEAL,.92);
        g.line(from,to.subtract(lane),UP,.04,TEAL,.92);
        if (full) for(int i=1;i<=3;i++) {
            var mid = from.lerp(to,.08*i).add(0,.54,0);
            g.frame(mid,right,UP,.6-i*.09,.6-i*.09,CENDU_RIM,frame,COPPER,.86);
        }
        g.quad(from.subtract(lane), to.subtract(lane), to.add(lane), from.add(lane), SHADE, .16, 0);
        g.line(from, to, UP, .072, SHADE, .86);
        g.line(from, to, UP, .036, IVORY, .94);
        Vec3 cap = right.scale(.22);
        g.line(to.subtract(cap), to.add(cap), UP, .038, COPPER, .90);
        if (quality >= 1) {
            double shift = ((p.started() + g.age) * .06) % .25;
            for (int i = 0; i < 3; i++) {
                double t = Math.min(.92, .15 + i * .25 + shift);
                Vec3 center = from.lerp(to, t);
                Vec3 left = center.subtract(f.scale(.15)).subtract(right.scale(.14));
                Vec3 edge = center.subtract(f.scale(.15)).add(right.scale(.14));
                g.line(left, center, UP, .034, COPPER, .88);
                g.line(edge, center, UP, .034, COPPER, .88);
            }
            if (quality >= 2) {
                g.frame(from.lerp(to, .5).add(0, .014, 0), f, right, length * .5, .21, CENDU_WAKE, frame, .62);
                g.frame(from.lerp(to, .5).add(0, .024, 0), f, right, length * .5, .17,
                        CENDU_GLOW_LINE, frame, TIDE_LIGHT, .28);
            }
        }
    }

    private static void sweep(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int frame, int quality) {
        double radians = Math.toRadians(p.angle());
        double start = Math.atan2(f.z, f.x) - radians * .5;
        double radius = p.radius();
        Vec3 center = p.from();
        if (p.life() == 3) {
            boolean outer = radius > 4;
            int segments = switch (quality) { case 0 -> 10; case 1 -> 12; case 2 -> 16; default -> 20; };
            double innerBand = outer ? (p.angle()>120 ? 4 : 3.6) : 0;
            double sweepCursor = ((p.started() + g.age) * .11) % 1.0;
            for (int i = 0; i < segments; i++) {
                double t0 = i / (double) segments, t1 = (i + 1.0) / segments;
                double a = start + radians * t0, b = start + radians * t1;
                Vec3 at = circle(center, radius, a, 0), end = circle(center, radius, b, 0);
                if (outer || i % 2 == 0) {
                    if (outer && quality >= 1) g.line(at, end, UP, .11, SHADE, .76);
                    g.line(at, end, UP, outer ? .068 : .058, outer ? COPPER : TEAL, .92);
                }
                if (quality >= 1) {
                    double fillInner = outer ? innerBand : Math.max(.8, radius * .45);
                    Vec3 ia = circle(center, fillInner, a, -.004), ib = circle(center, fillInner, b, -.004);
                    g.quad(ia, ib, end.add(0, -.004, 0), at.add(0, -.004, 0), SHADE, outer ? .20 : .08, 0);
                    if (outer) {
                        if (i % 2 == 0) g.line(circle(center, radius - .20, a, .012), at, UP, .038, COPPER, .80);
                        if (quality >= 2) {
                            double dist = Math.abs(((t0 + t1) * .5 - sweepCursor + 1.5) % 1.0 - .5);
                            if (dist < .16) {
                                g.line(at.add(0, .015, 0), end.add(0, .015, 0), UP, .072, IVORY, .94 * (1 - dist / .16));
                            }
                        }
                    }
                }
            }
            if (outer) {
                g.line(center, circle(center, radius, start, 0), UP, .042, COPPER, .88);
                g.line(center, circle(center, radius, start + radians, 0), UP, .042, COPPER, .88);
            }
            return;
        }
        double ease = easeOutQuart(g.progress);
        double height = (p.angle()>120 ? 2.2 : 1.2) * (.58 + .42 * Math.sin(Math.PI * g.progress));
        double lead = Math.min(1, .30 + .92 * ease);
        double tail = Math.min(lead - .14, Math.max(0, (g.progress - .18) * .95));
        int segments = switch (quality) { case 0 -> 7; case 1 -> 8; case 2 -> 10; default -> 12; };
        double flash = heroFlash(g.progress);
        for (int i = 0; i < segments; i++) {
            double u0 = i / (double) segments, u1 = (i + 1.0) / segments;
            double ta = tail + (lead - tail) * u0;
            double tb = tail + (lead - tail) * u1;
            double a = start + radians * ta, b = start + radians * tb;
            // Asymmetric crescent: thick energized leading shoulder, tapering tail.
            double wa = .28 + .64 * Math.pow(u0, .7) * Math.sin(Math.PI * Math.min(1, u0 * .92));
            double wb = .28 + .64 * Math.pow(u1, .7) * Math.sin(Math.PI * Math.min(1, u1 * .92));
            strip(g, center, a, b, radius - wa, radius - wb, radius, .04, height, CENDU_SWEEP, frame,
                    i, segments, 0xFFFFFF, .98 * (1 - .20 * g.progress));
            g.line(circle(center,radius,a,height),circle(center,radius,b,height),UP,.085,IVORY,.85);
            if (p.angle()>120) g.line(circle(center,radius,a,height*.82),circle(center,radius,b,height*.82),UP,.06,COPPER,.94);
            if (quality>=3 && i%2==0) {
                double life = g.progress;
                double altitude = height*.66 + 2.5*life - 3.4*life*life;
                var drop = circle(center,radius-.25+.25*life,a,Math.max(.03,altitude));
                g.frame(drop,side(drop.subtract(center).normalize()),UP,.14,.22,CENDU_FLAKES,frame,IVORY,.8*(1-life));
            }
            if (u0 >= .30 && u1 <= .90) {
                int rimColor = u1 > .68 && flash > .1 ? IVORY : COPPER;
                g.line(circle(center, radius - .03, a, .54), circle(center, radius - .03, b, .54), UP,
                        .076, rimColor, (.76 + .23 * flash) * (1 - .62 * g.progress));
            }
            if (i >= 1) {
                strip(g, center, a, b, radius - .24, radius - .24, radius, .14, .60,
                        CENDU_GLOW_LINE, frame, i, segments, WARM_LIGHT, (.28 + .20 * flash) * (1 - .55 * g.progress));
            }
            if (quality >= 1) {
                // Overlap the lower tidal wake directly into the blade's teal base so there is zero gap.
                strip(g, center, a, b, radius - wa * 1.28, radius - wb * 1.28, radius - .16, -.06, .34,
                        CENDU_WAKE, frame, i, segments, 0xFFFFFF, .86 * (1 - .25 * g.progress));
                if (quality >= 2 && i % 3 == 1) {
                    double mid = (a + b) / 2;
                    Vec3 outward = new Vec3(Math.cos(mid), 0, Math.sin(mid));
                    double arcLift = .18 + .36 * g.progress - .20 * g.progress * g.progress;
                    g.frame(circle(center, radius - .15 + .22 * g.progress, mid, arcLift), side(outward), UP,
                            .34, .32, CENDU_FLAKES, frame, .94 * (1 - .35 * g.progress));
                }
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

    private static void impact(AbilityMeshBuilder g, AbilityVfxPayload p, Vec3 f, int frame, int quality) {
        Vec3 center = p.from(), right = side(f), localUp = right.cross(f).normalize();
        if (p.angle() == CenduVfx.EVADE || p.angle() == CenduVfx.METAL || p.angle() == CenduVfx.SILVER) {
            double travel = easeOutQuart(g.progress);
            boolean metal = p.angle() == CenduVfx.METAL;
            boolean silver = p.angle() == CenduVfx.SILVER;
            for (int sign : new int[]{-1,1}) {
                var wing = right.scale(sign*(.24+.62*travel));
                var outer = center.add(wing).add(0,.32*travel,0);
                var inner = silver ? center.add(wing.scale(.2)) : metal ? center : center.subtract(wing).add(0,-.46,0);
                g.line(inner, outer, f, silver ? .036 : .086, metal ? COPPER : IVORY, 1-g.progress);
                g.frame(outer,right,localUp,.32,.36,CENDU_FLAKES,frame,1-g.progress);
            }
        }
        boolean perfect=p.angle()==CenduVfx.PERFECT || p.angle()==CenduVfx.BASIC_PERFECT;
        boolean tip=perfect || p.angle()==CenduVfx.TIP || p.angle()==CenduVfx.BASIC_TIP;
        boolean basic=CenduVfx.basic(p.angle());
        if (perfect) {
            for (int i=0;i<2;i++) {
                double r=.17+i*.15+.25*g.progress;
                g.frame(center,right,localUp,r,r,CENDU_RIM,frame,i==0?COPPER:TEAL,.98);
            }
            Vec3[] points={right,localUp,right.scale(-1),localUp.scale(-1)};
            for (int i=0;i<4;i++) g.line(center.add(points[i].scale(.27)),center.add(points[(i+1)%4].scale(.27)),f,.035,COPPER,1);
        }
        if (tip) g.line(center.subtract(f.scale(.62)),center,localUp,.024,IVORY,.92);
        if (p.angle()==CenduVfx.BASIC_SHAFT || p.angle()==0 || p.angle()==CenduVfx.SHIELD_BREAK)
            for (int side:new int[]{-1,1}) g.line(center,center.add(right.scale(side*.52)).add(0,.18,0),f,.057,TEAL,.88);
        double ease = easeOutQuart(g.progress);
        double size = p.radius() * (.68 + .68 * ease);
        double flash = heroFlash(g.progress);
        Vec3 front = center.subtract(f.scale(.035));
        g.frame(front, right, localUp, size, size, CENDU_IMPACT, frame, (tip ? 1 : .94) * (1 - .32 * g.progress));
        double burstAlpha = (tip ? .60 : .38) * flash + .08 * (1 - g.progress);
        g.frame(front, right, localUp, size * 1.10, size * 1.05, CENDU_GLOW_BURST, frame,
                tip ? IVORY : WARM_LIGHT, burstAlpha);
        if (!basic && flash > 0) {
            // Directional piercing exit streak along the spear vector.
            g.frame(center.add(f.scale(size * (.28 + .42 * ease))), f, localUp,
                    size * 1.08, size * .54, CENDU_EDGE, frame, flash * .92);
        }
        if (quality >= 1) {
            if (tip) {
                double rim = size * (1.05 + .52 * ease);
                g.frame(front, right, localUp, rim, rim, CENDU_RIM, frame, .90 * (1 - .38 * g.progress));
                if (quality >= 2) {
                    double rimGlowAlpha = .16 + .34 * Math.sin(Math.PI * Math.min(1, g.progress * 1.12));
                    g.frame(front, right, localUp, rim * 1.06, rim * 1.06, CENDU_GLOW_RIM, frame,
                            TIDE_LIGHT, rimGlowAlpha);
                }
            }
            g.frame(front, right, localUp, size * 1.72, size * 1.48, CENDU_FLAKES, frame, .95 * (1 - .22 * g.progress));
            if (quality >= 2 && !basic) {
                double seedOffset = (p.started() % 11) * .57;
                int sparkCount = (tip ? 9 : 5) + (quality >= 3 ? 4 : 0);
                for (int i = 0; i < sparkCount; i++) {
                    double angle = seedOffset + i * 2.39996;
                    Vec3 ray = right.scale(Math.cos(angle)).add(localUp.scale(Math.sin(angle)));
                    double travel = (.58 + .20 * (i % 3)) * ease;
                    // Push debris slightly outward so 1st-person crosshair & damage readout stay clear.
                    Vec3 at = front.add(ray.scale(size * (.34 + travel)))
                            .add(f.scale((tip ? .22 : .10) * ease))
                            .subtract(UP.scale(.22 * g.progress * g.progress));
                    g.line(at, at.add(ray.scale(size * (.32 - .16 * g.progress))).add(f.scale(.08)), f,
                            tip ? .034 : .026, i % 3 == 0 ? TEAL : i % 3 == 1 ? IVORY : COPPER,
                            .94 * (1 - .74 * g.progress));
                }
            }
        }
    }

    private static void refund(AbilityMeshBuilder g, AbilityVfxPayload p, int frame, int quality) {
        if (p.angle()==CenduVfx.FRACTURE || p.angle()==CenduVfx.SPLINTER) {
            var top = p.from().add(0,p.radius()+.33,0);
            var body = p.from().add(0,p.radius()*.55,0);
            for (var axis : new Vec3[]{X,Z}) {
                Vec3 normal = axis==X ? Z : X;
                for (int sign : new int[]{-1,1}) {
                    Vec3 corner = top.add(axis.scale(.16*sign));
                    g.line(top.add(0,.11,0),corner,normal,.04,COPPER,.95);
                    g.line(corner,top.add(0,-.18,0),normal,.04,COPPER,.95);
                    var a = body.add(axis.scale(sign*.36)).add(0,.26,0);
                    g.line(a,body.add(axis.scale(sign*.25)).add(0,-.3,0),normal,.044,TEAL,.9);
                }
                g.line(top.add(.0,.12,0),top.add(axis.scale(-.07)).add(0,-.12,0),normal,.04,IVORY,.98);
                if (p.angle()==CenduVfx.SPLINTER) g.frame(body,axis,UP,.68,.74,CENDU_FLAKES,frame,COPPER,.9);
            }
            return;
        }
        Vec3 center = p.from();
        double ease = easeOutQuart(g.progress);
        double radius = p.radius() * (.56 + .72 * ease);
        if (p.variant() == 4 && p.angle() == CenduVfx.PERFECT) {
            Vec3 f = direction(p.from(), p.to()), right = side(f);
            Vec3 prev = center.subtract(right.scale(radius));
            for (int i = 1; i <= 16; i++) {
                double angle = Math.PI * i / 16;
                Vec3 next = center.add(f.scale(radius * Math.sin(angle))).subtract(right.scale(radius * Math.cos(angle)));
                g.line(prev, next, UP, .08, COPPER, .98);
                prev = next;
            }
        }
        g.frame(center, X, Z, radius, radius, CENDU_RIM, frame, .92 * (1 - .18 * g.progress));
        g.frame(center.add(0, .025, 0), X, Z, radius * 1.12, radius * 1.12,
                CENDU_GLOW_RIM, frame, TIDE_LIGHT, .40 * (1 - .45 * g.progress));
        if (quality >= 1) {
            g.frame(center.add(0, .08, 0), X, Z, radius * .76, radius * .76, CENDU_WAKE, frame, .56);
            if (quality >= 2) {
                g.frame(center.add(0, .09 + .24 * ease, 0), X, Z, radius * .88, radius * .88,
                        CENDU_FLAKES, frame, .72 * (1 - .38 * g.progress));
            }
        }
    }

    private static void shield(AbilityMeshBuilder g, AbilityVfxPayload p, int quality) {
        int frame = cycleFrame(p, g.age);
        Vec3 center = p.from().add(0, .065, 0);
        double radius = p.radius() * (1.18 + .22 * g.progress);
        g.frame(center, X, Z, radius, radius, CENDU_RIM, frame, .90);
        g.frame(center.add(0, .016, 0), X, Z, radius * 1.20, radius * 1.20, CENDU_GLOW_RIM, frame, TIDE_LIGHT, .36);
        g.ring(center.add(0, .024, 0), radius * .86, .036, TEAL, .86);
        g.ring(center.add(0,.52,0),radius*.8,.038,TEAL,.78);
        if (p.angle()==3) g.ring(center.add(0,.94,0),radius*.74,.044,COPPER,.92);
        if (quality >= 1) {
            int panels = quality >= 3 ? 4 : 3;
            double spin = ((p.started() + g.age) * .12) % (Math.PI * 2);
            for (int i = 0; i < panels; i++) {
                double a = i * Math.PI * 2 / panels + spin;
                Vec3 radial = new Vec3(Math.cos(a), 0, Math.sin(a));
                Vec3 panel = center.add(radial.scale(radius * .62)).add(0, .48 + .20 * g.progress, 0);
                g.frame(panel, side(radial), UP, .32, .56, CENDU_WAKE, frame, .62);
                if (quality >= 2) {
                    g.frame(panel.add(radial.scale(.035)), side(radial), UP, .23, .44,
                            CENDU_FLAKES, frame, .64);
                }
            }
        }
    }
}
